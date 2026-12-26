package dev.linlang.lin.lexer;

import com.intellij.psi.tree.IElementType;
import dev.linlang.lin.LinLanguage;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;

public final class LinElementType extends IElementType {

    public LinElementType(@NotNull @NonNls String debugName) {
        super(debugName, LinLanguage.INSTANCE);
    }

    @Override
    public String toString() {
        return "LinElementType." + super.toString();
    }
}
