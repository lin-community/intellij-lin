package dev.linlang.lin.spec;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase;
import com.intellij.psi.tree.IElementType;
import dev.linlang.lin.highlight.LinSyntaxHighlighter;
import dev.linlang.lin.highlight.LinTextAttributes;
import org.jetbrains.annotations.NotNull;

public final class LinSpecSyntaxHighlighter extends SyntaxHighlighterBase {

    private static final LinSyntaxHighlighter BASE = new LinSyntaxHighlighter();
    private static final TextAttributesKey[] SPEC_KEYWORD_KEYS = pack(LinTextAttributes.KEYWORD);
    private static final TextAttributesKey[] SPEC_CAPABILITY_KEYS = pack(LinTextAttributes.CONST);

    @Override
    public @NotNull Lexer getHighlightingLexer() {
        return new LinSpecLexer();
    }

    @Override
    public TextAttributesKey @NotNull [] getTokenHighlights(IElementType tokenType) {
        if (tokenType == LinSpecTokenTypes.SPEC_KEYWORD) {
            return SPEC_KEYWORD_KEYS;
        }
        if (tokenType == LinSpecTokenTypes.SPEC_CAPABILITY) {
            return SPEC_CAPABILITY_KEYS;
        }
        return BASE.getTokenHighlights(tokenType);
    }
}
