package dev.linlang.lin.spec;

import com.intellij.lang.Language;
import org.jetbrains.annotations.NotNull;

public final class LinSpecLanguage extends Language {

    public static final LinSpecLanguage INSTANCE = new LinSpecLanguage();

    private LinSpecLanguage() {
        super("LinSpec");
    }

    @Override
    public @NotNull String getDisplayName() {
        return "Lin Spec";
    }
}
