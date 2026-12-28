package dev.linlang.lin.editor;

import com.intellij.lang.ASTNode;
import com.intellij.lang.folding.FoldingBuilderEx;
import com.intellij.lang.folding.FoldingDescriptor;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import dev.linlang.lin.lexer.LinTokenTypes;
import dev.linlang.lin.psi.LinFile;
import dev.linlang.lin.spec.LinSpecFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class LinFoldingBuilder extends FoldingBuilderEx implements DumbAware {

    @Override
    public FoldingDescriptor @NotNull [] buildFoldRegions(@NotNull PsiElement root, @NotNull Document document, boolean quick) {
        List<FoldingDescriptor> descriptors = new ArrayList<>();
        Set<TextRange> seen = new HashSet<>();

        if (root instanceof LinFile || root instanceof LinSpecFile) {
            addImportGroupFold(root, document, descriptors, seen);
        }

        // Collect all nodes for blocks, block comments, doc comment runs, and multiline strings.
        addDocCommentFolds(root, document, descriptors, seen);
        addMultilineStringFolds(root, document, descriptors, seen);

        for (PsiElement el : PsiTreeUtil.findChildrenOfType(root, PsiElement.class)) {
            ASTNode node = el.getNode();
            if (node == null) {
                continue;
            }
            IElementType type = node.getElementType();
            TextRange range = el.getTextRange();
            if (range == null || range.getLength() < 2) {
                continue;
            }
            if (type == LinTokenTypes.BLOCK || type == LinTokenTypes.BLOCK_COMMENT) {
                if (isMultiline(document, range) && seen.add(range)) {
                    descriptors.add(new FoldingDescriptor(node, range));
                }
            }
        }

        return descriptors.toArray(FoldingDescriptor.EMPTY_ARRAY);
    }

    private void addImportGroupFold(
            @NotNull PsiElement root,
            @NotNull Document document,
            @NotNull List<FoldingDescriptor> out,
            @NotNull Set<TextRange> seen
    ) {
        PsiElement firstImport = null;
        PsiElement lastImport = null;
        int count = 0;

        for (PsiElement child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
            ASTNode node = child.getNode();
            if (node == null) {
                continue;
            }
            IElementType type = node.getElementType();
            if (type == LinTokenTypes.IMPORT_DECL) {
                if (firstImport == null) {
                    firstImport = child;
                }
                lastImport = child;
                count++;
            } else if (LinTokenTypes.WHITESPACES.contains(type) || LinTokenTypes.COMMENTS.contains(type)) {
                continue;
            } else {
                break;
            }
        }

        if (count >= 2 && firstImport != null && lastImport != null) {
            TextRange range = new TextRange(firstImport.getTextRange().getStartOffset(), lastImport.getTextRange().getEndOffset());
            if (isMultiline(document, range) && seen.add(range)) {
                out.add(new FoldingDescriptor(firstImport.getNode(), range));
            }
        }
    }

    private void addDocCommentFolds(
            @NotNull PsiElement root,
            @NotNull Document document,
            @NotNull List<FoldingDescriptor> out,
            @NotNull Set<TextRange> seen
    ) {
        List<ASTNode> children = new ArrayList<>();
        collectSiblingDocContainers(root.getNode(), children);
        for (ASTNode container : children) {
            ASTNode first = null;
            ASTNode last = null;
            IElementType currentType = null;
            int lineCount = 0;

            for (ASTNode child = container.getFirstChildNode(); child != null; child = child.getTreeNext()) {
                IElementType type = child.getElementType();
                if (type == LinTokenTypes.DOC_COMMENT || type == LinTokenTypes.FILE_DOC_COMMENT) {
                    if (currentType == type && last != null && isConsecutiveLine(document, last, child)) {
                        last = child;
                        lineCount++;
                    } else {
                        emitDocFold(first, last, lineCount, out, seen);
                        first = child;
                        last = child;
                        currentType = type;
                        lineCount = 1;
                    }
                } else if (LinTokenTypes.WHITESPACES.contains(type)) {
                    if (lineCount > 0 && containsMoreThanOneNewline(child.getChars())) {
                        emitDocFold(first, last, lineCount, out, seen);
                        first = null;
                        last = null;
                        currentType = null;
                        lineCount = 0;
                    }
                } else {
                    emitDocFold(first, last, lineCount, out, seen);
                    first = null;
                    last = null;
                    currentType = null;
                    lineCount = 0;
                }
            }
            emitDocFold(first, last, lineCount, out, seen);
        }
    }

    private void collectSiblingDocContainers(@Nullable ASTNode node, @NotNull List<ASTNode> out) {
        if (node == null) {
            return;
        }
        IElementType type = node.getElementType();
        if (type == LinTokenTypes.BLOCK || node.getTreeParent() == null) {
            out.add(node);
        }
        for (ASTNode child = node.getFirstChildNode(); child != null; child = child.getTreeNext()) {
            if (child.getElementType() == LinTokenTypes.BLOCK) {
                collectSiblingDocContainers(child, out);
            }
        }
    }

    private void emitDocFold(
            @Nullable ASTNode first,
            @Nullable ASTNode last,
            int lineCount,
            @NotNull List<FoldingDescriptor> out,
            @NotNull Set<TextRange> seen
    ) {
        if (lineCount >= 3 && first != null && last != null) {
            TextRange range = new TextRange(first.getStartOffset(), last.getTextRange().getEndOffset());
            if (range.getLength() > 3 && seen.add(range)) {
                out.add(new FoldingDescriptor(first, range));
            }
        }
    }

    private void addMultilineStringFolds(
            @NotNull PsiElement root,
            @NotNull Document document,
            @NotNull List<FoldingDescriptor> out,
            @NotNull Set<TextRange> seen
    ) {
        List<ASTNode> leaves = new ArrayList<>();
        collectLeafNodes(root.getNode(), leaves);

        int i = 0;
        while (i < leaves.size()) {
            ASTNode leaf = leaves.get(i);
            if (leaf.getElementType() != LinTokenTypes.STRING_LITERAL) {
                i++;
                continue;
            }
            int hashCount = tripleStringOpenHashCount(leaf.getChars());
            if (hashCount < 0) {
                i++;
                continue;
            }
            String closeDelim = "\"\"\"" + "#".repeat(hashCount);
            int openStart = leaf.getStartOffset();
            int openDelimLen = hashCount + 3;
            CharSequence firstText = leaf.getChars();
            // Single-token triple string check (after opening delimiter)
            if (firstText.length() >= openDelimLen + closeDelim.length()
                    && endsWith(firstText, closeDelim)) {
                TextRange range = leaf.getTextRange();
                if (isMultiline(document, range) && seen.add(range)) {
                    out.add(new FoldingDescriptor(leaf, range));
                }
                i++;
                continue;
            }
            int interpDepth = 0;
            int closeEnd = -1;
            int j = i + 1;
            while (j < leaves.size()) {
                ASTNode cur = leaves.get(j);
                IElementType t = cur.getElementType();
                if (t == LinTokenTypes.INTERP_START) {
                    interpDepth++;
                } else if (t == LinTokenTypes.INTERP_END) {
                    interpDepth = Math.max(0, interpDepth - 1);
                } else if (interpDepth == 0 && t == LinTokenTypes.STRING_LITERAL) {
                    CharSequence chars = cur.getChars();
                    if (chars.length() == closeDelim.length() && chars.toString().equals(closeDelim)) {
                        closeEnd = cur.getTextRange().getEndOffset();
                        break;
                    }
                    if (chars.length() > closeDelim.length() && endsWith(chars, closeDelim)) {
                        closeEnd = cur.getTextRange().getEndOffset();
                        break;
                    }
                }
                j++;
            }
            if (closeEnd > openStart) {
                TextRange range = new TextRange(openStart, closeEnd);
                if (isMultiline(document, range) && seen.add(range)) {
                    out.add(new FoldingDescriptor(leaf, range));
                }
                i = j + 1;
            } else {
                i++;
            }
        }
    }

    private static void collectLeafNodes(@Nullable ASTNode node, @NotNull List<ASTNode> out) {
        if (node == null) {
            return;
        }
        ASTNode first = node.getFirstChildNode();
        if (first == null) {
            out.add(node);
            return;
        }
        for (ASTNode child = first; child != null; child = child.getTreeNext()) {
            collectLeafNodes(child, out);
        }
    }

    private static int tripleStringOpenHashCount(@NotNull CharSequence chars) {
        int hashes = 0;
        while (hashes < chars.length() && chars.charAt(hashes) == '#') {
            hashes++;
        }
        if (hashes + 3 <= chars.length()
                && chars.charAt(hashes) == '"'
                && chars.charAt(hashes + 1) == '"'
                && chars.charAt(hashes + 2) == '"') {
            return hashes;
        }
        return -1;
    }

    private static boolean endsWith(@NotNull CharSequence chars, @NotNull String suffix) {
        int len = suffix.length();
        if (chars.length() < len) {
            return false;
        }
        int start = chars.length() - len;
        for (int i = 0; i < len; i++) {
            if (chars.charAt(start + i) != suffix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isMultiline(@NotNull Document document, @NotNull TextRange range) {
        int startLine = document.getLineNumber(range.getStartOffset());
        int endLine = document.getLineNumber(Math.max(range.getStartOffset(), range.getEndOffset() - 1));
        return endLine > startLine;
    }

    private static boolean isConsecutiveLine(@NotNull Document document, @NotNull ASTNode prev, @NotNull ASTNode next) {
        int prevEndLine = document.getLineNumber(Math.max(prev.getStartOffset(), prev.getTextRange().getEndOffset() - 1));
        int nextStartLine = document.getLineNumber(next.getStartOffset());
        return nextStartLine == prevEndLine + 1;
    }

    private static boolean containsMoreThanOneNewline(@NotNull CharSequence ws) {
        int newlines = 0;
        for (int i = 0; i < ws.length(); i++) {
            char c = ws.charAt(i);
            if (c == '\n') {
                newlines++;
                if (newlines > 1) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public @Nullable String getPlaceholderText(@NotNull ASTNode node) {
        IElementType type = node.getElementType();
        if (type == LinTokenTypes.IMPORT_DECL) {
            return "import ...";
        }
        if (type == LinTokenTypes.BLOCK) {
            return "{...}";
        }
        if (type == LinTokenTypes.BLOCK_COMMENT) {
            return "/*...*/";
        }
        if (type == LinTokenTypes.DOC_COMMENT) {
            return "/// ...";
        }
        if (type == LinTokenTypes.FILE_DOC_COMMENT) {
            return "//! ...";
        }
        if (type == LinTokenTypes.STRING_LITERAL) {
            return "\"\"\"...\"\"\"";
        }
        return "...";
    }

    @Override
    public boolean isCollapsedByDefault(@NotNull ASTNode node) {
        return false;
    }
}
