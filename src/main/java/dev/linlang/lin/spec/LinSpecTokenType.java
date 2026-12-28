package dev.linlang.lin.spec;

import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;

public final class LinSpecTokenType extends IElementType {

    public LinSpecTokenType(@NotNull @NonNls String debugName) {
        super(debugName, LinSpecLanguage.INSTANCE);
    }

    @Override
    public String toString() {
        return "LinSpecTokenType." + super.toString();
    }
}
