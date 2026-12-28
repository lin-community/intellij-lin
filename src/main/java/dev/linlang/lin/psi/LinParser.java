package dev.linlang.lin.psi;

import com.intellij.lang.ASTNode;
import com.intellij.lang.PsiBuilder;
import com.intellij.lang.PsiParser;
import com.intellij.psi.tree.IElementType;
import dev.linlang.lin.lexer.LinTokenTypes;
import dev.linlang.lin.spec.LinSpecTokenTypes;
import org.jetbrains.annotations.NotNull;

/**
 * Lightweight, fault-tolerant parser wrapping {@code import ...}, {@code {...}}, {@code (...)},
 * and {@code [...]} into composite nodes while keeping every leaf token intact for LSP4IJ,
 * semantic annotation, navigation, and code folding.
 */
public final class LinParser implements PsiParser {

    @Override
    public @NotNull ASTNode parse(@NotNull IElementType root, @NotNull PsiBuilder builder) {
        PsiBuilder.Marker rootMarker = builder.mark();
        while (!builder.eof()) {
            IElementType type = builder.getTokenType();
            if (type == LinTokenTypes.KEYWORD && "import".equals(builder.getTokenText())) {
                parseImport(builder);
            } else if (type == LinTokenTypes.LBRACE) {
                parseGroup(builder, LinTokenTypes.LBRACE, LinTokenTypes.RBRACE, LinTokenTypes.BLOCK);
            } else if (type == LinTokenTypes.LPAREN) {
                parseGroup(builder, LinTokenTypes.LPAREN, LinTokenTypes.RPAREN, LinTokenTypes.PAREN_GROUP);
            } else if (type == LinTokenTypes.LBRACKET) {
                parseGroup(builder, LinTokenTypes.LBRACKET, LinTokenTypes.RBRACKET, LinTokenTypes.BRACKET_GROUP);
            } else {
                builder.advanceLexer();
            }
        }
        rootMarker.done(root);
        return builder.getTreeBuilt();
    }

    private void parseImport(@NotNull PsiBuilder builder) {
        PsiBuilder.Marker marker = builder.mark();
        builder.advanceLexer(); // consume 'import'
        while (!builder.eof()) {
            IElementType type = builder.getTokenType();
            if (type == LinTokenTypes.LBRACE) {
                parseGroup(builder, LinTokenTypes.LBRACE, LinTokenTypes.RBRACE, LinTokenTypes.BLOCK);
                break;
            }
            if (type == LinTokenTypes.SEMICOLON) {
                builder.advanceLexer();
                break;
            }
            if (type == LinTokenTypes.KEYWORD || type == LinSpecTokenTypes.SPEC_KEYWORD) {
                break;
            }
            if (type == LinTokenTypes.AT) {
                break;
            }
            // Stop at newline if the next token starts a new statement/declaration.
            if (hasNewlineBefore(builder) && type != LinTokenTypes.DOT) {
                break;
            }
            builder.advanceLexer();
        }
        marker.done(LinTokenTypes.IMPORT_DECL);
    }

    private void parseGroup(
            @NotNull PsiBuilder builder,
            @NotNull IElementType open,
            @NotNull IElementType close,
            @NotNull IElementType nodeType
    ) {
        PsiBuilder.Marker marker = builder.mark();
        builder.advanceLexer(); // consume opening delimiter
        while (!builder.eof()) {
            IElementType type = builder.getTokenType();
            if (type == close) {
                builder.advanceLexer();
                break;
            }
            if (type == LinTokenTypes.LBRACE) {
                parseGroup(builder, LinTokenTypes.LBRACE, LinTokenTypes.RBRACE, LinTokenTypes.BLOCK);
            } else if (type == LinTokenTypes.LPAREN) {
                parseGroup(builder, LinTokenTypes.LPAREN, LinTokenTypes.RPAREN, LinTokenTypes.PAREN_GROUP);
            } else if (type == LinTokenTypes.LBRACKET) {
                parseGroup(builder, LinTokenTypes.LBRACKET, LinTokenTypes.RBRACKET, LinTokenTypes.BRACKET_GROUP);
            } else {
                builder.advanceLexer();
            }
        }
        marker.done(nodeType);
    }

    private static boolean hasNewlineBefore(@NotNull PsiBuilder builder) {
        CharSequence text = builder.getOriginalText();
        int offset = builder.getCurrentOffset();
        int idx = offset - 1;
        while (idx >= 0) {
            char c = text.charAt(idx);
            if (c == '\n' || c == '\r') {
                return true;
            }
            if (c == ' ' || c == '\t') {
                idx--;
                continue;
            }
            break;
        }
        return false;
    }
}
