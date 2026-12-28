package dev.linlang.lin.spec;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.tree.IElementType;
import dev.linlang.lin.lexer.LinLexer;
import dev.linlang.lin.lexer.LinTokenTypes;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Lexer for {@code .lins} (Lin Spec) files wrapping {@link LinLexer} and reclassifying
 * contract keywords and policy capability tokens while preserving backtick-escaped identifiers.
 */
public final class LinSpecLexer extends LexerBase {

    private final LinLexer delegate = new LinLexer();
    private @Nullable IElementType currentType;

    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        delegate.start(buffer, startOffset, endOffset, initialState);
        reclassify();
    }

    @Override
    public int getState() {
        return delegate.getState();
    }

    @Override
    public @Nullable IElementType getTokenType() {
        return currentType;
    }

    @Override
    public int getTokenStart() {
        return delegate.getTokenStart();
    }

    @Override
    public int getTokenEnd() {
        return delegate.getTokenEnd();
    }

    @Override
    public void advance() {
        delegate.advance();
        reclassify();
    }

    @Override
    public @NotNull CharSequence getBufferSequence() {
        return delegate.getBufferSequence();
    }

    @Override
    public int getBufferEnd() {
        return delegate.getBufferEnd();
    }

    private void reclassify() {
        IElementType base = delegate.getTokenType();
        if (base == null) {
            currentType = null;
            return;
        }
        if (base == LinTokenTypes.IDENTIFIER || base == LinTokenTypes.KEYWORD) {
            CharSequence buf = delegate.getBufferSequence();
            int start = delegate.getTokenStart();
            int end = delegate.getTokenEnd();
            if (start < end && buf.charAt(start) != '`') {
                String text = buf.subSequence(start, end).toString();
                if (base == LinTokenTypes.IDENTIFIER && LinSpecTokenTypes.SPEC_KEYWORDS.contains(text)) {
                    currentType = LinSpecTokenTypes.SPEC_KEYWORD;
                    return;
                }
                if (LinSpecTokenTypes.SPEC_CAPABILITIES.contains(text)) {
                    currentType = LinSpecTokenTypes.SPEC_CAPABILITY;
                    return;
                }
            }
        }
        currentType = base;
    }
}
