package dev.linlang.lin.navigation;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import com.redhat.devtools.lsp4ij.LanguageServerManager;
import com.redhat.devtools.lsp4ij.ServerStatus;
import dev.linlang.lin.LinExecutable;
import dev.linlang.lin.lexer.LinTokenTypes;
import dev.linlang.lin.psi.LinFile;
import dev.linlang.lin.spec.LinSpecFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Native go-to-declaration handler complementing {@code lin lsp}:
 * <ul>
 *   <li>{@code import} module paths and selective import items</li>
 *   <li>{@code @Embed("...")} asset paths (rejecting absolute &amp; traversal paths)</li>
 *   <li>{@code prelude} built-in symbols (when not shadowed locally)</li>
 *   <li>Offline local/same-module fallback when {@code linLsp} is not started</li>
 * </ul>
 */
public final class LinGotoDeclarationHandler implements GotoDeclarationHandler, DumbAware {

    @Override
    public PsiElement @Nullable [] getGotoDeclarationTargets(@Nullable PsiElement sourceElement, int offset, Editor editor) {
        if (sourceElement == null) {
            return null;
        }
        PsiFile file = sourceElement.getContainingFile();
        if (file instanceof LinSpecFile) {
            return handleSpecTarget(sourceElement, file);
        }
        if (!(file instanceof LinFile)) {
            return null;
        }
        VirtualFile vf = file.getVirtualFile();
        if (vf == null || !vf.isInLocalFileSystem()) {
            return null;
        }
        Project project = file.getProject();
        Path currentPath = Paths.get(vf.getPath());
        String exe = safeResolveExe(project);
        String linHome = System.getenv("LIN_HOME");
        String userHome = System.getProperty("user.home");

        // 1. import paths and selective import symbols
        PsiElement importDecl = findEnclosingImport(sourceElement);
        if (importDecl != null) {
            PsiElement[] importTargets = handleImportTarget(project, sourceElement, importDecl, currentPath, exe, linHome, userHome);
            if (importTargets != null) {
                return importTargets;
            }
        }

        // 2. @Embed("...") string literal
        ASTNode node = sourceElement.getNode();
        if (node != null && node.getElementType() == LinTokenTypes.STRING_LITERAL) {
            PsiElement[] embedTargets = handleEmbedTarget(project, sourceElement, currentPath);
            if (embedTargets != null) {
                return embedTargets;
            }
        }

        // 3. Prelude built-ins (not shadowed locally) & offline fallback
        IElementType type = node == null ? null : node.getElementType();
        if (type == LinTokenTypes.IDENTIFIER || type == LinTokenTypes.BUILTIN_TYPE) {
            String symbol = sourceElement.getText();
            if (symbol != null && !symbol.isEmpty()) {
                boolean locallyDeclared = LinModuleResolver.findDeclarationLine(currentPath, symbol) > 0;
                if (!locallyDeclared) {
                    LinModuleResolver.ResolvedTarget prelude = LinModuleResolver.resolvePreludeSymbol(symbol, exe, linHome);
                    if (prelude != null) {
                        PsiElement target = toPsiElement(project, prelude);
                        if (target != null) {
                            return new PsiElement[]{target};
                        }
                    }
                }

                // 4. Offline fallback ONLY when linLsp is not started
                if (!isLspStarted(project)) {
                    LinModuleResolver.ResolvedTarget local = findLocalOrSiblingDecl(currentPath, symbol);
                    if (local != null) {
                        PsiElement target = toPsiElement(project, local);
                        if (target != null) {
                            return new PsiElement[]{target};
                        }
                    }
                }
            }
        }

        return null;
    }

    private PsiElement @Nullable [] handleSpecTarget(@NotNull PsiElement sourceElement, @NotNull PsiFile file) {
        Project project = file.getProject();
        if (isLspStarted(project)) {
            return null;
        }
        VirtualFile vf = file.getVirtualFile();
        if (vf == null || !vf.isInLocalFileSystem()) {
            return null;
        }
        ASTNode node = sourceElement.getNode();
        if (node == null || node.getElementType() != LinTokenTypes.IDENTIFIER) {
            return null;
        }
        String symbol = sourceElement.getText();
        if (symbol == null || symbol.isEmpty()) {
            return null;
        }
        PsiElement prev = PsiTreeUtil.prevVisibleLeaf(sourceElement);
        if (prev == null) {
            return null;
        }
        Path currentPath = Paths.get(vf.getPath());
        IElementType prevType = prev.getNode().getElementType();
        if (prevType == LinTokenTypes.KEYWORD && isSpecNavigableDeclKeyword(prev.getText())) {
            LinModuleResolver.ResolvedTarget found = LinModuleResolver.findSiblingLinDeclaration(currentPath, symbol, null);
            if (found != null) {
                PsiElement target = toPsiElement(project, found);
                if (target != null) {
                    return new PsiElement[]{target};
                }
            }
            return null;
        }
        // Handle `fun Type.Method(...)` when clicking `Method`
        if (prevType == LinTokenTypes.DOT) {
            PsiElement receiver = PsiTreeUtil.prevVisibleLeaf(prev);
            if (receiver != null && receiver.getNode().getElementType() == LinTokenTypes.IDENTIFIER) {
                PsiElement maybeFun = PsiTreeUtil.prevVisibleLeaf(receiver);
                if (maybeFun != null
                        && maybeFun.getNode().getElementType() == LinTokenTypes.KEYWORD
                        && "fun".equals(maybeFun.getText())) {
                    LinModuleResolver.ResolvedTarget found = LinModuleResolver.findSiblingLinDeclaration(
                            currentPath, symbol, receiver.getText()
                    );
                    if (found != null) {
                        PsiElement target = toPsiElement(project, found);
                        if (target != null) {
                            return new PsiElement[]{target};
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean isSpecNavigableDeclKeyword(@Nullable String text) {
        return "fun".equals(text) || "struct".equals(text) || "enum".equals(text) || "trait".equals(text);
    }

    private PsiElement @Nullable [] handleImportTarget(
            @NotNull Project project,
            @NotNull PsiElement sourceElement,
            @NotNull PsiElement importDecl,
            @NotNull Path currentPath,
            @Nullable String exe,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        ASTNode srcNode = sourceElement.getNode();
        if (srcNode == null || srcNode.getElementType() != LinTokenTypes.IDENTIFIER) {
            return null;
        }
        String text = importDecl.getText();
        int relOffset = sourceElement.getTextRange().getStartOffset() - importDecl.getTextRange().getStartOffset();
        int braceOpen = text.indexOf('{');

        String modulePath = extractImportModulePath(text);
        if (modulePath == null || modulePath.isEmpty()) {
            return null;
        }

        LinModuleResolver.ResolvedTarget modTarget = LinModuleResolver.resolveImport(
                currentPath, modulePath, exe, linHome, userHome
        );
        if (modTarget == null) {
            return null;
        }

        // Clicking inside `{ Foo; Bar as Baz }`
        if (braceOpen >= 0 && relOffset > braceOpen) {
            String sym = sourceElement.getText();
            LinModuleResolver.ResolvedTarget symTarget = LinModuleResolver.resolveImportSymbol(modTarget.path(), sym);
            if (symTarget != null) {
                PsiElement el = toPsiElement(project, symTarget);
                if (el != null) {
                    return new PsiElement[]{el};
                }
            }
        }

        PsiElement el = toPsiElement(project, modTarget);
        return el == null ? null : new PsiElement[]{el};
    }

    private PsiElement @Nullable [] handleEmbedTarget(
            @NotNull Project project,
            @NotNull PsiElement sourceElement,
            @NotNull Path currentPath
    ) {
        if (!isInsideEmbedCall(sourceElement)) {
            return null;
        }
        String raw = sourceElement.getText();
        if (raw == null) {
            return null;
        }
        // Strip surrounding quotes if present (LinLexer may split string body from delimiters).
        String unquoted = stripQuotes(raw);
        if (unquoted.isEmpty()) {
            return null;
        }
        LinModuleResolver.ResolvedTarget target = LinModuleResolver.resolveEmbed(currentPath, unquoted);
        if (target == null) {
            return null;
        }
        PsiElement el = toPsiElement(project, target);
        return el == null ? null : new PsiElement[]{el};
    }

    private static boolean isInsideEmbedCall(@NotNull PsiElement stringLeaf) {
        PsiElement parent = stringLeaf.getParent();
        if (parent == null || parent.getNode().getElementType() != LinTokenTypes.PAREN_GROUP) {
            return false;
        }
        PsiElement prev = PsiTreeUtil.prevVisibleLeaf(parent);
        if (prev == null || !"Embed".equals(prev.getText())) {
            return false;
        }
        PsiElement beforePrev = PsiTreeUtil.prevVisibleLeaf(prev);
        return beforePrev != null && "@".equals(beforePrev.getText());
    }

    private static @Nullable PsiElement findEnclosingImport(@NotNull PsiElement el) {
        PsiElement cur = el;
        while (cur != null && !(cur instanceof PsiFile)) {
            ASTNode n = cur.getNode();
            if (n != null && n.getElementType() == LinTokenTypes.IMPORT_DECL) {
                return cur;
            }
            cur = cur.getParent();
        }
        return null;
    }

    private static @Nullable String extractImportModulePath(@NotNull String importText) {
        String s = importText.trim();
        if (!s.startsWith("import")) {
            return null;
        }
        s = s.substring("import".length()).trim();
        int cut = s.length();
        int brace = s.indexOf('{');
        if (brace >= 0 && brace < cut) {
            cut = brace;
        }
        int asIdx = indexOfWord(s, "as");
        if (asIdx >= 0 && asIdx < cut) {
            cut = asIdx;
        }
        int semi = s.indexOf(';');
        if (semi >= 0 && semi < cut) {
            cut = semi;
        }
        String mod = s.substring(0, cut).replaceAll("\\s+", "");
        return mod.isEmpty() ? null : mod;
    }

    private static int indexOfWord(@NotNull String s, @NotNull String word) {
        int idx = 0;
        while ((idx = s.indexOf(word, idx)) >= 0) {
            boolean leftOk = idx == 0 || !Character.isJavaIdentifierPart(s.charAt(idx - 1));
            int after = idx + word.length();
            boolean rightOk = after >= s.length() || !Character.isJavaIdentifierPart(s.charAt(after));
            if (leftOk && rightOk) {
                return idx;
            }
            idx = after;
        }
        return -1;
    }

    private static @Nullable LinModuleResolver.ResolvedTarget findLocalOrSiblingDecl(@NotNull Path currentPath, @NotNull String symbol) {
        int line = LinModuleResolver.findDeclarationLine(currentPath, symbol);
        if (line > 0) {
            return new LinModuleResolver.ResolvedTarget(currentPath, line);
        }
        Path dir = currentPath.getParent();
        if (dir == null || !Files.isDirectory(dir)) {
            return null;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> siblings = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.endsWith(".lin") && !n.endsWith("_test.lin") && !p.equals(currentPath);
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .limit(128)
                    .toList();
            for (Path sibling : siblings) {
                int sibLine = LinModuleResolver.findDeclarationLine(sibling, symbol);
                if (sibLine > 0) {
                    return new LinModuleResolver.ResolvedTarget(sibling, sibLine);
                }
            }
        } catch (IOException ignored) {
            // Skip unreadable directory.
        }
        return null;
    }

    private static @NotNull String stripQuotes(@NotNull String s) {
        String t = s;
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1);
        }
        return t.trim();
    }

    static boolean isLspStarted(@NotNull Project project) {
        try {
            return LanguageServerManager.getInstance(project).getServerStatus("linLsp") == ServerStatus.started;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static @Nullable String safeResolveExe(@NotNull Project project) {
        try {
            return LinExecutable.resolve(project);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static @Nullable PsiElement toPsiElement(@NotNull Project project, @NotNull LinModuleResolver.ResolvedTarget target) {
        VirtualFile vf = LocalFileSystem.getInstance().findFileByNioFile(target.path());
        if (vf == null) {
            return null;
        }
        PsiManager pm = PsiManager.getInstance(project);
        if (vf.isDirectory()) {
            return pm.findDirectory(vf);
        }
        PsiFile psiFile = pm.findFile(vf);
        if (psiFile == null) {
            return null;
        }
        if (target.line() <= 1) {
            return psiFile;
        }
        Document doc = PsiDocumentManager.getInstance(project).getDocument(psiFile);
        if (doc == null) {
            return psiFile;
        }
        int lineIdx = Math.min(target.line() - 1, Math.max(0, doc.getLineCount() - 1));
        int offset = doc.getLineStartOffset(lineIdx);
        // Advance past leading indentation so cursor lands on declaration text.
        CharSequence chars = doc.getCharsSequence();
        int lineEnd = doc.getLineEndOffset(lineIdx);
        while (offset < lineEnd && (chars.charAt(offset) == ' ' || chars.charAt(offset) == '\t')) {
            offset++;
        }
        PsiElement el = psiFile.findElementAt(offset);
        return el != null ? el : psiFile;
    }
}
