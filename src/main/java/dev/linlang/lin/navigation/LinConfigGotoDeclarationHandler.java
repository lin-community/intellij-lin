package dev.linlang.lin.navigation;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import dev.linlang.lin.LinExecutable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Go-to-declaration handler for {@code lin.toml} and {@code lin.lock} with ZERO dependency
 * on {@code org.toml.lang}, ensuring compatibility across IntelliJ IDEA, GoLand, CLion, etc.
 */
public final class LinConfigGotoDeclarationHandler implements GotoDeclarationHandler, DumbAware {

    @Override
    public PsiElement @Nullable [] getGotoDeclarationTargets(@Nullable PsiElement sourceElement, int offset, Editor editor) {
        if (sourceElement == null) {
            return null;
        }
        PsiFile file = sourceElement.getContainingFile();
        if (file == null) {
            return null;
        }
        String name = file.getName();
        if (!"lin.toml".equals(name) && !"lin.lock".equals(name)) {
            return null;
        }
        VirtualFile vf = file.getVirtualFile();
        if (vf == null || !vf.isInLocalFileSystem()) {
            return null;
        }
        Project project = file.getProject();
        Document doc = PsiDocumentManager.getInstance(project).getDocument(file);
        if (doc == null) {
            return null;
        }
        int clamped = Math.max(0, Math.min(offset, doc.getTextLength()));
        int lineIndex = doc.getLineNumber(clamped);
        int colIndex = clamped - doc.getLineStartOffset(lineIndex);

        Path configPath = Paths.get(vf.getPath());
        String exe = safeResolveExe(project);
        LinModuleResolver.ResolvedTarget target = LinModuleResolver.resolveConfigTarget(
                configPath,
                lineIndex,
                colIndex,
                exe,
                System.getenv("LIN_HOME"),
                System.getProperty("user.home")
        );
        if (target == null) {
            return null;
        }
        PsiElement el = LinGotoDeclarationHandler.toPsiElement(project, target);
        return el == null ? null : new PsiElement[]{el};
    }

    private static @Nullable String safeResolveExe(@NotNull Project project) {
        try {
            return LinExecutable.resolve(project);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
