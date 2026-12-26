package dev.linlang.lin.highlight;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import dev.linlang.lin.lexer.LinLexer;
import dev.linlang.lin.lexer.LinTokenTypes;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

public final class LinSyntaxHighlighter extends SyntaxHighlighterBase {

    private static final TextAttributesKey[] EMPTY = new TextAttributesKey[0];

    private static final Map<IElementType, TextAttributesKey[]> TOKEN_MAP = Map.ofEntries(
            Map.entry(LinTokenTypes.KEYWORD, pack(LinTextAttributes.KEYWORD)),
            Map.entry(LinTokenTypes.BOOLEAN_LITERAL, pack(LinTextAttributes.BOOLEAN)),
            Map.entry(LinTokenTypes.SELF_TYPE, pack(LinTextAttributes.BUILTIN_TYPE)),
            Map.entry(LinTokenTypes.BUILD_TARGET, pack(LinTextAttributes.CONST)),
            Map.entry(LinTokenTypes.BUILTIN_TYPE, pack(LinTextAttributes.BUILTIN_TYPE)),
            Map.entry(LinTokenTypes.LINE_COMMENT, pack(LinTextAttributes.LINE_COMMENT)),
            Map.entry(LinTokenTypes.DOC_COMMENT, pack(LinTextAttributes.DOC_COMMENT)),
            Map.entry(LinTokenTypes.FILE_DOC_COMMENT, pack(LinTextAttributes.DOC_COMMENT)),
            Map.entry(LinTokenTypes.BLOCK_COMMENT, pack(LinTextAttributes.BLOCK_COMMENT)),
            Map.entry(LinTokenTypes.STRING_LITERAL, pack(LinTextAttributes.STRING)),
            Map.entry(LinTokenTypes.BYTE_STRING_LITERAL, pack(LinTextAttributes.STRING)),
            Map.entry(LinTokenTypes.CHAR_LITERAL, pack(LinTextAttributes.STRING)),
            Map.entry(LinTokenTypes.BYTE_LITERAL, pack(LinTextAttributes.STRING)),
            Map.entry(LinTokenTypes.STRING_ESCAPE, pack(LinTextAttributes.STRING_ESCAPE)),
            Map.entry(LinTokenTypes.INTERP_START, pack(LinTextAttributes.INTERPOLATION)),
            Map.entry(LinTokenTypes.INTERP_END, pack(LinTextAttributes.INTERPOLATION)),
            Map.entry(LinTokenTypes.INTEGER_LITERAL, pack(LinTextAttributes.NUMBER)),
            Map.entry(LinTokenTypes.FLOAT_LITERAL, pack(LinTextAttributes.NUMBER)),
            Map.entry(LinTokenTypes.ASM_NUMBER, pack(LinTextAttributes.NUMBER)),
            Map.entry(LinTokenTypes.OPERATOR, pack(LinTextAttributes.OPERATOR)),
            Map.entry(LinTokenTypes.LBRACE, pack(LinTextAttributes.BRACES)),
            Map.entry(LinTokenTypes.RBRACE, pack(LinTextAttributes.BRACES)),
            Map.entry(LinTokenTypes.LPAREN, pack(LinTextAttributes.PARENTHESES)),
            Map.entry(LinTokenTypes.RPAREN, pack(LinTextAttributes.PARENTHESES)),
            Map.entry(LinTokenTypes.LBRACKET, pack(LinTextAttributes.BRACKETS)),
            Map.entry(LinTokenTypes.RBRACKET, pack(LinTextAttributes.BRACKETS)),
            Map.entry(LinTokenTypes.DOT, pack(LinTextAttributes.DOT)),
            Map.entry(LinTokenTypes.COMMA, pack(LinTextAttributes.COMMA)),
            Map.entry(LinTokenTypes.SEMICOLON, pack(LinTextAttributes.SEMICOLON)),
            Map.entry(LinTokenTypes.AT, pack(LinTextAttributes.ATTRIBUTE)),
            Map.entry(LinTokenTypes.ASM_MNEMONIC, pack(LinTextAttributes.ASM_MNEMONIC)),
            Map.entry(LinTokenTypes.ASM_DIRECTIVE, pack(LinTextAttributes.ASM_DIRECTIVE)),
            Map.entry(LinTokenTypes.ASM_REGISTER, pack(LinTextAttributes.ASM_REGISTER)),
            Map.entry(LinTokenTypes.ASM_LABEL, pack(LinTextAttributes.ASM_LABEL)),
            Map.entry(TokenType.BAD_CHARACTER, pack(LinTextAttributes.BAD_CHARACTER))
    );

    @Override
    public @NotNull Lexer getHighlightingLexer() {
        return new LinLexer();
    }

    @Override
    public TextAttributesKey @NotNull [] getTokenHighlights(IElementType tokenType) {
        return TOKEN_MAP.getOrDefault(tokenType, EMPTY);
    }
}
