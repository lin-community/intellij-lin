package dev.linlang.lin.spec;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import org.jetbrains.annotations.NotNull;

public final class LinSpecFile extends PsiFileBase {

    public LinSpecFile(@NotNull FileViewProvider viewProvider) {
        super(viewProvider, LinSpecLanguage.INSTANCE);
    }

    @Override
    public @NotNull FileType getFileType() {
        return LinSpecFileType.INSTANCE;
    }

    @Override
    public String toString() {
        return "Lin Spec File";
    }
}
