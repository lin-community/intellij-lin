package dev.linlang.lin;

import com.intellij.openapi.fileTypes.LanguageFileType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

public final class LinFileType extends LanguageFileType {

    public static final LinFileType INSTANCE = new LinFileType();

    private LinFileType() {
        super(LinLanguage.INSTANCE);
    }

    @Override
    public @NotNull String getName() {
        return "Lin";
    }

    @Override
    public @NotNull String getDescription() {
        return "Lin language file";
    }

    @Override
    public @NotNull String getDefaultExtension() {
        return "lin";
    }

    @Override
    public @Nullable Icon getIcon() {
        return LinIcons.FILE;
    }
}
