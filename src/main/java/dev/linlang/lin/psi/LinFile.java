package dev.linlang.lin.psi;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import dev.linlang.lin.LinFileType;
import dev.linlang.lin.LinLanguage;
import org.jetbrains.annotations.NotNull;

public final class LinFile extends PsiFileBase {

    public LinFile(@NotNull FileViewProvider viewProvider) {
        super(viewProvider, LinLanguage.INSTANCE);
    }

    @Override
    public @NotNull FileType getFileType() {
        return LinFileType.INSTANCE;
    }

    @Override
    public String toString() {
        return "Lin File";
    }
}
