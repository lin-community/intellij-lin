package dev.linlang.lin.editor;

import com.intellij.codeInsight.editorActions.SimpleTokenSetQuoteHandler;
import dev.linlang.lin.lexer.LinTokenTypes;

public final class LinQuoteHandler extends SimpleTokenSetQuoteHandler {

    public LinQuoteHandler() {
        super(
                LinTokenTypes.STRING_LITERAL,
                LinTokenTypes.BYTE_STRING_LITERAL,
                LinTokenTypes.CHAR_LITERAL,
                LinTokenTypes.BYTE_LITERAL
        );
    }
}
