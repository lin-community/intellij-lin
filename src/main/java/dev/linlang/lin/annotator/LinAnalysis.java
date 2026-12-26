package dev.linlang.lin.annotator;

import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import dev.linlang.lin.lexer.LinLexer;
import dev.linlang.lin.lexer.LinTokenTypes;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Pure Java, unit-testable semantic analyzer for Lin source text.
 * Uses {@link LinLexer} directly and has zero dependency on {@code Project} / {@code PsiFile}.
 */
public final class LinAnalysis {

    public enum HighlightKind {
        KEYWORD,
        ATTRIBUTE,
        TYPE_NAME,
        ENUM_VARIANT,
        FUNCTION_DECL,
        FUNCTION_CALL,
        CONST,
        PARAMETER,
        LOCAL_VAR,
        MUTABLE_VAR,
        FIELD,
        LABEL,
        ASM_OPTION
    }

    public enum UnusedImportKind {
        WHOLE_IMPORT,
        SELECTIVE_ITEM
    }

    public record HighlightSpan(int start, int end, @NotNull HighlightKind kind) {
    }

    public record UnusedImportSpan(
            int start,
            int end,
            int removeStart,
            int removeEnd,
            @NotNull UnusedImportKind kind,
            @NotNull String modulePath,
            @NotNull String symbolName,
            @NotNull String message
    ) {
    }

    public record UnusedDeclSpan(int start, int end, @NotNull String name, @NotNull String message) {
    }

    public record UnusedLocalSpan(int start, int end, @NotNull String name, @NotNull String message) {
    }

    public record AnalysisResult(
            @NotNull List<HighlightSpan> highlights,
            @NotNull List<UnusedImportSpan> unusedImports,
            @NotNull List<UnusedDeclSpan> unusedDecls,
            @NotNull List<UnusedLocalSpan> unusedLocals
    ) {
    }

    private record Tok(int start, int end, @NotNull IElementType type, @NotNull String text, int index) {
    }

    private record ImportItem(
            @NotNull String originalName,
            @NotNull String boundName,
            int itemStart,
            int itemEnd,
            int tokStart,
            int tokEnd
    ) {
    }

    private record ParsedImport(
            int stmtStart,
            int stmtEnd,
            @NotNull String modulePath,
            @Nullable String alias,
            int aliasStart,
            int aliasEnd,
            @NotNull List<ImportItem> items,
            boolean reExport,
            int startTokIdx,
            int endTokIdx
    ) {
    }

    private record TopDecl(int start, int end, @NotNull String name, @NotNull String kind) {
    }

    private static final class Binding {
        final @NotNull String name;
        final int start;
        final int end;
        final boolean mutable;
        final boolean parameter;
        final boolean localDecl;
        boolean used;

        Binding(@NotNull String name, int start, int end, boolean mutable, boolean parameter, boolean localDecl) {
            this.name = name;
            this.start = start;
            this.end = end;
            this.mutable = mutable;
            this.parameter = parameter;
            this.localDecl = localDecl;
        }
    }

    private static final Set<String> EXEMPT_ATTRS = Set.of(
            "Test", "Bench", "Export", "Extern", "Used",
            "PanicHandler", "Interrupt", "Naked", "Weak", "When"
    );

    private LinAnalysis() {
    }

    public static @NotNull AnalysisResult analyze(@NotNull CharSequence text) {
        return analyze(text, Set.of(), false, false, null);
    }

    public static @NotNull AnalysisResult analyze(
            @NotNull CharSequence text,
            @NotNull Set<String> externalRefs,
            boolean skipCrossFile,
            boolean includeOfflineUnusedLocals,
            @Nullable Function<String, Set<String>> extensionMethodsProvider
    ) {
        String source = text.toString();
        List<Tok> tokens = lexSignificant(source);

        List<HighlightSpan> highlights = new ArrayList<>();
        List<ParsedImport> imports = new ArrayList<>();
        List<TopDecl> privateTopDecls = new ArrayList<>();
        List<Binding> allLocalBindings = new ArrayList<>();
        Set<Integer> importTokIndices = new HashSet<>();
        Set<Integer> declNameTokIndices = new HashSet<>();
        Set<String> usedPrefixes = new HashSet<>();
        Set<String> usedIdentsOutsideImports = new HashSet<>();
        Set<String> calledMethods = new HashSet<>();

        // Pass 1: parse imports
        int idx = 0;
        while (idx < tokens.size()) {
            Tok t = tokens.get(idx);
            if (isKeyword(t, "import")) {
                boolean isReExport = idx > 0 && (isKeyword(tokens.get(idx - 1), "pub") || isKeyword(tokens.get(idx - 1), "internal"));
                ParsedImport imp = parseImport(source, tokens, idx, isReExport);
                imports.add(imp);
                for (int k = imp.startTokIdx; k <= imp.endTokIdx; k++) {
                    importTokIndices.add(k);
                }
                idx = imp.endTokIdx + 1;
                continue;
            }
            idx++;
        }

        // Pass 2: collect semantic highlights, lexical scopes, private top decls, and usage sets
        Deque<Map<String, Binding>> scopes = new ArrayDeque<>();
        scopes.push(new HashMap<>());
        Map<String, Binding> pendingScopeBindings = new HashMap<>();
        int braceDepth = 0;
        int parenDepth = 0;
        int bracketDepth = 0;
        boolean inAsmHeader = false;
        int asmHeaderParenDepth = 0;
        boolean inFunHeader = false;
        boolean inFunParams = false;
        int funParamParenDepth = 0;
        boolean expectParamName = false;
        boolean nextParamMutable = false;
        List<String> pendingAttrs = new ArrayList<>();
        boolean pendingPubOrInternal = false;

        // Track brace frames that hold loop/param/struct info
        Deque<Boolean> isStructLitStack = new ArrayDeque<>();
        isStructLitStack.push(false);

        for (int i = 0; i < tokens.size(); i++) {
            Tok t = tokens.get(i);
            Tok prev = i > 0 ? tokens.get(i - 1) : null;
            Tok next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
            Tok prev2 = i > 1 ? tokens.get(i - 2) : null;

            // Collect usage outside imports
            if (!importTokIndices.contains(i) && t.type == LinTokenTypes.IDENTIFIER) {
                if (next != null && (next.type == LinTokenTypes.DOT || (next.type == LinTokenTypes.OPERATOR && "?.".equals(next.text)))) {
                    usedPrefixes.add(t.text);
                }
                if (prev != null && prev.type == LinTokenTypes.DOT && next != null && next.type == LinTokenTypes.LPAREN) {
                    calledMethods.add(t.text);
                }
                if (prev != null && prev.type == LinTokenTypes.OPERATOR && "?.".equals(prev.text)
                        && next != null && next.type == LinTokenTypes.LPAREN) {
                    calledMethods.add(t.text);
                }
            }

            // Attributes: `@Attr`, `@file:Attr`, `@mod.Attr`
            if (t.type == LinTokenTypes.AT && next != null) {
                if (isIdentText(next, "file") && i + 2 < tokens.size() && tokens.get(i + 2).type == LinTokenTypes.COLON
                        && i + 3 < tokens.size() && tokens.get(i + 3).type == LinTokenTypes.IDENTIFIER) {
                    Tok colon = tokens.get(i + 2);
                    Tok attr = tokens.get(i + 3);
                    highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.KEYWORD));
                    highlights.add(new HighlightSpan(colon.start, colon.end, HighlightKind.ATTRIBUTE));
                    highlights.add(new HighlightSpan(attr.start, attr.end, HighlightKind.ATTRIBUTE));
                    pendingAttrs.add(attr.text);
                } else if (next.type == LinTokenTypes.IDENTIFIER) {
                    if (i + 2 < tokens.size() && tokens.get(i + 2).type == LinTokenTypes.DOT
                            && i + 3 < tokens.size() && tokens.get(i + 3).type == LinTokenTypes.IDENTIFIER) {
                        highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.ATTRIBUTE));
                        Tok attr = tokens.get(i + 3);
                        highlights.add(new HighlightSpan(attr.start, attr.end, HighlightKind.ATTRIBUTE));
                        usedPrefixes.add(next.text);
                        pendingAttrs.add(next.text + "." + attr.text);
                    } else {
                        highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.ATTRIBUTE));
                        pendingAttrs.add(next.text);
                    }
                }
            }

            // Track asm(...) header
            if (isKeyword(t, "asm") && next != null && next.type == LinTokenTypes.LPAREN) {
                inAsmHeader = true;
                asmHeaderParenDepth = parenDepth;
            }

            // Brace/paren/bracket tracking
            if (t.type == LinTokenTypes.LPAREN) {
                parenDepth++;
                if (inFunHeader && !inFunParams && bracketDepth == 0) {
                    inFunParams = true;
                    funParamParenDepth = parenDepth;
                    expectParamName = true;
                    nextParamMutable = false;
                }
                continue;
            }
            if (t.type == LinTokenTypes.RPAREN) {
                if (inFunParams && parenDepth == funParamParenDepth) {
                    inFunParams = false;
                    inFunHeader = false;
                    expectParamName = false;
                    nextParamMutable = false;
                }
                parenDepth = Math.max(0, parenDepth - 1);
                if (inAsmHeader && parenDepth <= asmHeaderParenDepth) {
                    inAsmHeader = false;
                }
                continue;
            }
            if (t.type == LinTokenTypes.LBRACKET) {
                bracketDepth++;
                continue;
            }
            if (t.type == LinTokenTypes.RBRACKET) {
                bracketDepth = Math.max(0, bracketDepth - 1);
                continue;
            }
            if (t.type == LinTokenTypes.LBRACE) {
                braceDepth++;
                Map<String, Binding> newScope = new HashMap<>();
                if (!pendingScopeBindings.isEmpty() && !importTokIndices.contains(i)) {
                    newScope.putAll(pendingScopeBindings);
                    pendingScopeBindings.clear();
                }
                scopes.push(newScope);
                boolean looksStructLit = prev != null && prev.type == LinTokenTypes.DOT;
                isStructLitStack.push(looksStructLit);
                pendingAttrs.clear();
                pendingPubOrInternal = false;
                inFunHeader = false;
                continue;
            }
            if (t.type == LinTokenTypes.RBRACE) {
                if (scopes.size() > 1) {
                    scopes.pop();
                }
                if (isStructLitStack.size() > 1) {
                    isStructLitStack.pop();
                }
                braceDepth = Math.max(0, braceDepth - 1);
                pendingAttrs.clear();
                pendingPubOrInternal = false;
                continue;
            }

            // Inside asm(...) header: `.Pure` / `.NoReturn` options
            if (inAsmHeader && t.type == LinTokenTypes.DOT && next != null && next.type == LinTokenTypes.IDENTIFIER) {
                highlights.add(new HighlightSpan(t.start, next.end, HighlightKind.ASM_OPTION));
                continue;
            }

            // Contextual keywords
            if (t.type == LinTokenTypes.IDENTIFIER) {
                if ("type".equals(t.text) && braceDepth == 0 && !importTokIndices.contains(i)
                        && (prev == null || prev.type == LinTokenTypes.RBRACE || isKeyword(prev, "pub")
                        || isKeyword(prev, "internal") || prev.type == LinTokenTypes.SEMICOLON
                        || hasNewlineBetween(source, prev.end, t.start))
                        && next != null && next.type == LinTokenTypes.IDENTIFIER
                        && isTypeAliasFollowing(tokens, i + 1)) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.KEYWORD));
                    highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.TYPE_NAME));
                    declNameTokIndices.add(i + 1);
                    pendingAttrs.clear();
                    pendingPubOrInternal = false;
                    continue;
                }
                if ("as".equals(t.text)) {
                    if (importTokIndices.contains(i)
                            || (prev != null && isExprEnd(prev) && next != null && isTypeStart(next))) {
                        highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.KEYWORD));
                        continue;
                    }
                }
                if ("where".equals(t.text) && !importTokIndices.contains(i)
                        && prev != null && (prev.type == LinTokenTypes.RPAREN || prev.type == LinTokenTypes.RBRACKET
                        || prev.type == LinTokenTypes.IDENTIFIER || prev.type == LinTokenTypes.BUILTIN_TYPE)
                        && next != null && (next.type == LinTokenTypes.IDENTIFIER || next.type == LinTokenTypes.SELF_TYPE)) {
                    // Do not treat `let where = ...` or `.where` as keyword
                    if (prev.type != LinTokenTypes.DOT && !isKeyword(prev, "let") && !isKeyword(prev, "var")) {
                        highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.KEYWORD));
                        continue;
                    }
                }
                if ("dyn".equals(t.text) && !importTokIndices.contains(i)
                        && (prev == null || prev.type != LinTokenTypes.DOT)
                        && !isKeyword(prev, "let") && !isKeyword(prev, "var")
                        && next != null && (next.type == LinTokenTypes.IDENTIFIER || next.type == LinTokenTypes.BUILTIN_TYPE)) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.KEYWORD));
                    continue;
                }
            }

            // Track visibility modifiers & clear attrs on unrelated top-level tokens
            if (isKeyword(t, "pub") || isKeyword(t, "internal")) {
                pendingPubOrInternal = true;
                continue;
            }

            // Track parameter declarations inside `fun name(...)`
            if (inFunParams && parenDepth == funParamParenDepth) {
                if (t.type == LinTokenTypes.COMMA) {
                    expectParamName = true;
                    nextParamMutable = false;
                    continue;
                }
                if (expectParamName) {
                    if (isKeyword(t, "var")) {
                        nextParamMutable = true;
                        continue;
                    }
                    if (isKeyword(t, "self")) {
                        expectParamName = false;
                        nextParamMutable = false;
                        continue;
                    }
                    if (t.type == LinTokenTypes.IDENTIFIER) {
                        boolean isMut = nextParamMutable;
                        highlights.add(new HighlightSpan(t.start, t.end, isMut ? HighlightKind.MUTABLE_VAR : HighlightKind.PARAMETER));
                        Binding b = new Binding(t.text, t.start, t.end, isMut, true, false);
                        pendingScopeBindings.put(t.text, b);
                        expectParamName = false;
                        nextParamMutable = false;
                        continue;
                    }
                }
            }

            // Declaration headers: fun / struct / enum / trait / const
            if (isKeyword(t, "fun") && next != null && next.type == LinTokenTypes.IDENTIFIER) {
                highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.FUNCTION_DECL));
                declNameTokIndices.add(i + 1);
                inFunHeader = true;
                pendingScopeBindings.clear();
                if (braceDepth == 0 && !pendingPubOrInternal && isEligiblePrivateDecl(next.text, pendingAttrs)) {
                    privateTopDecls.add(new TopDecl(next.start, next.end, next.text, "function"));
                }
                pendingAttrs.clear();
                pendingPubOrInternal = false;
                continue;
            }
            if ((isKeyword(t, "struct") || isKeyword(t, "enum") || isKeyword(t, "trait"))
                    && next != null && next.type == LinTokenTypes.IDENTIFIER) {
                highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.TYPE_NAME));
                declNameTokIndices.add(i + 1);
                pendingAttrs.clear();
                pendingPubOrInternal = false;
                continue;
            }
            if (isKeyword(t, "const") && next != null && next.type == LinTokenTypes.IDENTIFIER) {
                highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.CONST));
                declNameTokIndices.add(i + 1);
                if (braceDepth == 0 && !pendingPubOrInternal && isEligiblePrivateDecl(next.text, pendingAttrs)) {
                    privateTopDecls.add(new TopDecl(next.start, next.end, next.text, "constant"));
                }
                pendingAttrs.clear();
                pendingPubOrInternal = false;
                continue;
            }

            // Local variable declarations: `var x` / `let x`
            if ((isKeyword(t, "var") || isKeyword(t, "let")) && !inFunParams && !inAsmHeader
                    && next != null && next.type == LinTokenTypes.IDENTIFIER) {
                boolean isMut = "var".equals(t.text);
                boolean isLocal = braceDepth > 0;
                Binding b = new Binding(next.text, next.start, next.end, isMut, false, isLocal);
                scopes.peek().put(next.text, b);
                if (isLocal) {
                    allLocalBindings.add(b);
                }
                highlights.add(new HighlightSpan(next.start, next.end, isMut ? HighlightKind.MUTABLE_VAR : HighlightKind.LOCAL_VAR));
                declNameTokIndices.add(i + 1);
                pendingAttrs.clear();
                pendingPubOrInternal = false;
                continue;
            }

            // `for x in ...` binds loop variable in upcoming block scope
            if (isKeyword(t, "for") && next != null && next.type == LinTokenTypes.IDENTIFIER
                    && i + 2 < tokens.size() && isKeyword(tokens.get(i + 2), "in")) {
                Binding b = new Binding(next.text, next.start, next.end, false, false, true);
                pendingScopeBindings.put(next.text, b);
                highlights.add(new HighlightSpan(next.start, next.end, HighlightKind.LOCAL_VAR));
                declNameTokIndices.add(i + 1);
                continue;
            }

            // Loop labels: `lbl: for` and `break lbl` / `continue lbl`
            if (t.type == LinTokenTypes.IDENTIFIER && !importTokIndices.contains(i)) {
                if (next != null && next.type == LinTokenTypes.COLON
                        && i + 2 < tokens.size() && isKeyword(tokens.get(i + 2), "for")) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.LABEL));
                    continue;
                }
                if (prev != null && (isKeyword(prev, "break") || isKeyword(prev, "continue"))) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.LABEL));
                    continue;
                }
            }

            // Dot-preceded tokens: `.Variant`, `.Variant(...)`, `.method(`, `.field`
            if (prev != null && prev.type == LinTokenTypes.DOT && t.type == LinTokenTypes.IDENTIFIER
                    && !importTokIndices.contains(i) && !inAsmHeader) {
                boolean precededByExpr = prev2 != null && isExprEnd(prev2);
                if (!precededByExpr && isUpperStart(t.text)) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.ENUM_VARIANT));
                    continue;
                }
                if (next != null && next.type == LinTokenTypes.LPAREN) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.FUNCTION_CALL));
                    continue;
                }
                if (precededByExpr) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.FIELD));
                    continue;
                }
            }

            // Optional chain method call `?.method(` or field `?.field`
            if (prev != null && prev.type == LinTokenTypes.OPERATOR && "?.".equals(prev.text)
                    && t.type == LinTokenTypes.IDENTIFIER && !importTokIndices.contains(i)) {
                if (next != null && next.type == LinTokenTypes.LPAREN) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.FUNCTION_CALL));
                } else {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.FIELD));
                }
                continue;
            }

            // Identifiers outside imports / declaration name positions
            if (t.type == LinTokenTypes.IDENTIFIER && !importTokIndices.contains(i) && !declNameTokIndices.contains(i)) {
                // Record identifier reference for unused private top-level & selective import checks
                if (prev == null || prev.type != LinTokenTypes.DOT) {
                    usedIdentsOutsideImports.add(t.text);
                }

                // Skip struct-literal field key: `.{ field: val; field2: val2 }`
                if (isStructLitStack.peek() && next != null && next.type == LinTokenTypes.COLON
                        && (prev == null || prev.type == LinTokenTypes.LBRACE || prev.type == LinTokenTypes.SEMICOLON
                        || prev.type == LinTokenTypes.COMMA || hasNewlineBetween(source, prev.end, t.start))) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.FIELD));
                    continue;
                }

                // Direct call: `Foo(` (when not preceded by declaration keywords)
                if (next != null && next.type == LinTokenTypes.LPAREN
                        && (prev == null || !isDeclKeyword(prev))
                        && (prev == null || prev.type != LinTokenTypes.AT)) {
                    highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.FUNCTION_CALL));
                    // Also check if calling a variable holding a closure
                    Binding b = lookupBinding(scopes, t.text);
                    if (b != null) {
                        b.used = true;
                    }
                    continue;
                }

                // Lexical scope lookup for var/let/param highlighting and usage tracking
                if (prev == null || prev.type != LinTokenTypes.DOT) {
                    Binding b = lookupBinding(scopes, t.text);
                    if (b != null) {
                        b.used = true;
                        if (b.mutable) {
                            highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.MUTABLE_VAR));
                        } else if (b.parameter) {
                            highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.PARAMETER));
                        } else {
                            highlights.add(new HighlightSpan(t.start, t.end, HighlightKind.LOCAL_VAR));
                        }
                        continue;
                    }
                }
            }

            // Reset pending attrs/pub when seeing a token that ends a declaration prefix without matching
            if (braceDepth == 0 && !pendingAttrs.isEmpty()
                    && t.type != LinTokenTypes.AT && t.type != LinTokenTypes.IDENTIFIER
                    && t.type != LinTokenTypes.COLON && t.type != LinTokenTypes.DOT
                    && t.type != LinTokenTypes.LPAREN && t.type != LinTokenTypes.RPAREN
                    && parenDepth == 0) {
                pendingAttrs.clear();
            }
        }

        // Pass 3: unused imports (with conservative extension-method preservation)
        List<UnusedImportSpan> unusedImports = new ArrayList<>();
        for (ParsedImport imp : imports) {
            if (imp.reExport) {
                continue;
            }
            if (!imp.items.isEmpty()) {
                int unusedCount = 0;
                List<ImportItem> unusedItems = new ArrayList<>();
                for (ImportItem item : imp.items) {
                    if (!usedIdentsOutsideImports.contains(item.boundName)
                            && !usedPrefixes.contains(item.boundName)) {
                        unusedCount++;
                        unusedItems.add(item);
                    }
                }
                if (unusedCount > 0) {
                    boolean allUnused = unusedCount == imp.items.size();
                    for (ImportItem item : unusedItems) {
                        int remStart;
                        int remEnd;
                        if (allUnused && imp.items.size() == 1) {
                            int[] lineRange = expandToFullLine(source, imp.stmtStart, imp.stmtEnd);
                            remStart = lineRange[0];
                            remEnd = lineRange[1];
                        } else {
                            int[] itemRange = expandSelectiveItemRemoval(source, imp, item);
                            remStart = itemRange[0];
                            remEnd = itemRange[1];
                        }
                        unusedImports.add(new UnusedImportSpan(
                                item.tokStart,
                                item.tokEnd,
                                remStart,
                                remEnd,
                                UnusedImportKind.SELECTIVE_ITEM,
                                imp.modulePath,
                                item.boundName,
                                "Unused imported symbol '" + item.boundName + "'"
                        ));
                    }
                }
            } else {
                String prefix = imp.alias != null ? imp.alias : lastSegment(imp.modulePath);
                boolean isUsed = usedPrefixes.contains(prefix);
                if (!isUsed && extensionMethodsProvider != null && !calledMethods.isEmpty()) {
                    Set<String> extMethods = extensionMethodsProvider.apply(imp.modulePath);
                    if (extMethods != null) {
                        for (String cm : calledMethods) {
                            if (extMethods.contains(cm)) {
                                isUsed = true;
                                break;
                            }
                        }
                    }
                }
                if (!isUsed) {
                    int[] lineRange = expandToFullLine(source, imp.stmtStart, imp.stmtEnd);
                    int hlStart = imp.alias != null ? imp.aliasStart : imp.stmtStart;
                    int hlEnd = imp.alias != null ? imp.aliasEnd : imp.stmtEnd;
                    unusedImports.add(new UnusedImportSpan(
                            hlStart,
                            hlEnd,
                            lineRange[0],
                            lineRange[1],
                            UnusedImportKind.WHOLE_IMPORT,
                            imp.modulePath,
                            prefix,
                            "Unused import '" + imp.modulePath + "'"
                    ));
                }
            }
        }

        // Pass 4: unused private top-level functions / consts (conservative cross-file check)
        List<UnusedDeclSpan> unusedDecls = new ArrayList<>();
        if (!skipCrossFile) {
            for (TopDecl decl : privateTopDecls) {
                if (!usedIdentsOutsideImports.contains(decl.name) && !externalRefs.contains(decl.name)) {
                    unusedDecls.add(new UnusedDeclSpan(
                            decl.start,
                            decl.end,
                            decl.name,
                            "Unused private " + decl.kind + " '" + decl.name + "'"
                    ));
                }
            }
        }

        // Pass 5: offline fallback for unused local let/var
        List<UnusedLocalSpan> unusedLocals = new ArrayList<>();
        if (includeOfflineUnusedLocals) {
            for (Binding b : allLocalBindings) {
                if (!b.localDecl || b.used) {
                    continue;
                }
                if (b.name.equals("_") || b.name.startsWith("_")) {
                    continue;
                }
                unusedLocals.add(new UnusedLocalSpan(
                        b.start,
                        b.end,
                        b.name,
                        "Unused local variable '" + b.name + "'"
                ));
            }
        }

        return new AnalysisResult(highlights, unusedImports, unusedDecls, unusedLocals);
    }

    /**
     * Collects all identifiers referenced in the given source (excluding comments and plain strings,
     * including {@code ${ident}} interpolations and {@code asm} placeholders).
     */
    public static @NotNull Set<String> collectIdentifierReferences(@NotNull CharSequence source) {
        Set<String> refs = new HashSet<>();
        LinLexer lexer = new LinLexer();
        lexer.start(source, 0, source.length(), 0);
        while (lexer.getTokenType() != null) {
            if (lexer.getTokenType() == LinTokenTypes.IDENTIFIER) {
                refs.add(source.subSequence(lexer.getTokenStart(), lexer.getTokenEnd()).toString());
            }
            lexer.advance();
        }
        return refs;
    }

    private static @NotNull List<Tok> lexSignificant(@NotNull CharSequence source) {
        List<Tok> out = new ArrayList<>();
        LinLexer lexer = new LinLexer();
        lexer.start(source, 0, source.length(), 0);
        while (lexer.getTokenType() != null) {
            IElementType type = lexer.getTokenType();
            if (type != TokenType.WHITE_SPACE && !LinTokenTypes.COMMENTS.contains(type)) {
                int s = lexer.getTokenStart();
                int e = lexer.getTokenEnd();
                out.add(new Tok(s, e, type, source.subSequence(s, e).toString(), out.size()));
            }
            lexer.advance();
        }
        return out;
    }

    private static @NotNull ParsedImport parseImport(
            @NotNull String source,
            @NotNull List<Tok> tokens,
            int startIdx,
            boolean isReExport
    ) {
        Tok impTok = tokens.get(startIdx);
        int i = startIdx + 1;
        StringBuilder modPath = new StringBuilder();
        String alias = null;
        int aliasStart = -1;
        int aliasEnd = -1;
        List<ImportItem> items = new ArrayList<>();
        int endIdx = startIdx;

        // Read dotted module path
        while (i < tokens.size()) {
            Tok t = tokens.get(i);
            if (t.type == LinTokenTypes.IDENTIFIER || t.type == LinTokenTypes.BUILTIN_TYPE) {
                modPath.append(t.text);
                endIdx = i;
                i++;
                if (i < tokens.size() && tokens.get(i).type == LinTokenTypes.DOT) {
                    modPath.append('.');
                    endIdx = i;
                    i++;
                    continue;
                }
                break;
            }
            break;
        }

        // Optional `as Alias`
        if (i < tokens.size() && isIdentText(tokens.get(i), "as")
                && !hasNewlineBetween(source, tokens.get(endIdx).end, tokens.get(i).start)) {
            if (i + 1 < tokens.size() && tokens.get(i + 1).type == LinTokenTypes.IDENTIFIER) {
                Tok aliasTok = tokens.get(i + 1);
                alias = aliasTok.text;
                aliasStart = aliasTok.start;
                aliasEnd = aliasTok.end;
                endIdx = i + 1;
                i += 2;
            }
        }

        // Optional selective import `{ Foo; Bar as Baz }`
        if (i < tokens.size() && tokens.get(i).type == LinTokenTypes.LBRACE
                && !hasNewlineBetween(source, tokens.get(endIdx).end, tokens.get(i).start)) {
            i++; // consume `{`
            while (i < tokens.size() && tokens.get(i).type != LinTokenTypes.RBRACE) {
                Tok t = tokens.get(i);
                if (t.type == LinTokenTypes.IDENTIFIER || t.type == LinTokenTypes.BUILTIN_TYPE) {
                    String orig = t.text;
                    String bound = orig;
                    int itemStart = t.start;
                    int itemEnd = t.end;
                    int tokStart = t.start;
                    int tokEnd = t.end;
                    i++;
                    if (i + 1 < tokens.size() && isIdentText(tokens.get(i), "as")
                            && tokens.get(i + 1).type == LinTokenTypes.IDENTIFIER) {
                        Tok a = tokens.get(i + 1);
                        bound = a.text;
                        itemEnd = a.end;
                        tokStart = a.start;
                        tokEnd = a.end;
                        i += 2;
                    }
                    items.add(new ImportItem(orig, bound, itemStart, itemEnd, tokStart, tokEnd));
                } else {
                    i++;
                }
            }
            if (i < tokens.size() && tokens.get(i).type == LinTokenTypes.RBRACE) {
                endIdx = i;
                i++;
            } else {
                endIdx = Math.max(endIdx, i - 1);
            }
        }

        // Optional trailing semicolon
        if (i < tokens.size() && tokens.get(i).type == LinTokenTypes.SEMICOLON
                && !hasNewlineBetween(source, tokens.get(endIdx).end, tokens.get(i).start)) {
            endIdx = i;
        }

        return new ParsedImport(
                impTok.start,
                tokens.get(endIdx).end,
                modPath.toString(),
                alias,
                aliasStart,
                aliasEnd,
                items,
                isReExport,
                startIdx,
                endIdx
        );
    }

    private static int[] expandToFullLine(@NotNull String source, int start, int end) {
        int s = start;
        while (s > 0 && (source.charAt(s - 1) == ' ' || source.charAt(s - 1) == '\t')) {
            s--;
        }
        int e = end;
        while (e < source.length() && (source.charAt(e) == ' ' || source.charAt(e) == '\t')) {
            e++;
        }
        if (e < source.length() && source.charAt(e) == '\r') {
            e++;
        }
        if (e < source.length() && source.charAt(e) == '\n') {
            e++;
        }
        return new int[]{s, e};
    }

    private static int[] expandSelectiveItemRemoval(@NotNull String source, @NotNull ParsedImport imp, @NotNull ImportItem item) {
        int s = item.itemStart;
        int e = item.itemEnd;
        // Try consuming trailing separator (`;` or `,`) and whitespace
        int after = e;
        while (after < imp.stmtEnd && (source.charAt(after) == ' ' || source.charAt(after) == '\t')) {
            after++;
        }
        if (after < imp.stmtEnd && (source.charAt(after) == ';' || source.charAt(after) == ',')) {
            after++;
            while (after < imp.stmtEnd && (source.charAt(after) == ' ' || source.charAt(after) == '\t')) {
                after++;
            }
            return new int[]{s, after};
        }
        // Otherwise consume leading separator (`;` or `,`) and whitespace
        int before = s;
        while (before > imp.stmtStart && (source.charAt(before - 1) == ' ' || source.charAt(before - 1) == '\t')) {
            before--;
        }
        if (before > imp.stmtStart && (source.charAt(before - 1) == ';' || source.charAt(before - 1) == ',')) {
            before--;
            while (before > imp.stmtStart && (source.charAt(before - 1) == ' ' || source.charAt(before - 1) == '\t')) {
                before--;
            }
            return new int[]{before, e};
        }
        return new int[]{s, e};
    }

    private static @Nullable Binding lookupBinding(@NotNull Deque<Map<String, Binding>> scopes, @NotNull String name) {
        for (Map<String, Binding> scope : scopes) {
            Binding b = scope.get(name);
            if (b != null) {
                return b;
            }
        }
        return null;
    }

    private static boolean isEligiblePrivateDecl(@NotNull String name, @NotNull List<String> attrs) {
        if ("Main".equals(name) || name.startsWith("_")) {
            return false;
        }
        for (String attr : attrs) {
            int dot = attr.lastIndexOf('.');
            String simple = dot >= 0 ? attr.substring(dot + 1) : attr;
            if (EXEMPT_ATTRS.contains(simple)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isTypeAliasFollowing(@NotNull List<Tok> tokens, int nameIdx) {
        if (nameIdx + 1 >= tokens.size()) {
            return false;
        }
        Tok after = tokens.get(nameIdx + 1);
        if (after.type == LinTokenTypes.LBRACKET) {
            return true;
        }
        return after.type == LinTokenTypes.OPERATOR && "=".equals(after.text);
    }

    private static boolean isKeyword(@Nullable Tok t, @NotNull String kw) {
        return t != null && t.type == LinTokenTypes.KEYWORD && kw.equals(t.text);
    }

    private static boolean isIdentText(@Nullable Tok t, @NotNull String text) {
        return t != null && t.type == LinTokenTypes.IDENTIFIER && text.equals(t.text);
    }

    private static boolean isDeclKeyword(@NotNull Tok t) {
        return t.type == LinTokenTypes.KEYWORD && (
                "fun".equals(t.text) || "struct".equals(t.text) || "enum".equals(t.text)
                        || "trait".equals(t.text) || "def".equals(t.text) || "const".equals(t.text)
        );
    }

    private static boolean isExprEnd(@NotNull Tok t) {
        return t.type == LinTokenTypes.IDENTIFIER
                || t.type == LinTokenTypes.BUILTIN_TYPE
                || t.type == LinTokenTypes.SELF_TYPE
                || t.type == LinTokenTypes.BUILD_TARGET
                || t.type == LinTokenTypes.INTEGER_LITERAL
                || t.type == LinTokenTypes.FLOAT_LITERAL
                || t.type == LinTokenTypes.STRING_LITERAL
                || t.type == LinTokenTypes.BYTE_STRING_LITERAL
                || t.type == LinTokenTypes.CHAR_LITERAL
                || t.type == LinTokenTypes.BYTE_LITERAL
                || t.type == LinTokenTypes.BOOLEAN_LITERAL
                || t.type == LinTokenTypes.RPAREN
                || t.type == LinTokenTypes.RBRACKET
                || t.type == LinTokenTypes.RBRACE
                || (t.type == LinTokenTypes.KEYWORD && "self".equals(t.text))
                || (t.type == LinTokenTypes.OPERATOR && "?".equals(t.text));
    }

    private static boolean isTypeStart(@NotNull Tok t) {
        return t.type == LinTokenTypes.IDENTIFIER
                || t.type == LinTokenTypes.BUILTIN_TYPE
                || t.type == LinTokenTypes.SELF_TYPE
                || t.type == LinTokenTypes.LBRACKET
                || t.type == LinTokenTypes.LPAREN
                || (t.type == LinTokenTypes.OPERATOR && ("?".equals(t.text) || "^".equals(t.text) || "*".equals(t.text)));
    }

    private static boolean isUpperStart(@NotNull String s) {
        return !s.isEmpty() && Character.isUpperCase(s.codePointAt(0));
    }

    private static boolean hasNewlineBetween(@NotNull String source, int from, int to) {
        int s = Math.max(0, from);
        int e = Math.min(source.length(), to);
        for (int i = s; i < e; i++) {
            char c = source.charAt(i);
            if (c == '\n' || c == '\r') {
                return true;
            }
        }
        return false;
    }

    private static @NotNull String lastSegment(@NotNull String modPath) {
        int dot = modPath.lastIndexOf('.');
        return dot >= 0 ? modPath.substring(dot + 1) : modPath;
    }
}
