package dev.linlang.lin.spec;

import com.intellij.openapi.fileTypes.LanguageFileType;
import dev.linlang.lin.LinIcons;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

public final class LinSpecFileType extends LanguageFileType {

    public static final LinSpecFileType INSTANCE = new LinSpecFileType();

    private LinSpecFileType() {
        super(LinSpecLanguage.INSTANCE);
    }

    @Override
    public @NotNull String getName() {
        return "Lin Spec";
    }

    @Override
    public @NotNull String getDescription() {
        return "Lin specification contract file";
    }

    @Override
    public @NotNull String getDefaultExtension() {
        return "lins";
    }

    @Override
    public @Nullable Icon getIcon() {
        return LinIcons.FILE;
    }
}
