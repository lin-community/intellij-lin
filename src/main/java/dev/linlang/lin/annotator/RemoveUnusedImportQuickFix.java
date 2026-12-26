package dev.linlang.lin.annotator;

import com.intellij.codeInsight.intention.impl.BaseIntentionAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;

public final class RemoveUnusedImportQuickFix extends BaseIntentionAction {

    private final int removeStart;
    private final int removeEnd;
    private final @NotNull String label;

    public RemoveUnusedImportQuickFix(int removeStart, int removeEnd, @NotNull LinAnalysis.UnusedImportKind kind) {
        this.removeStart = removeStart;
        this.removeEnd = removeEnd;
        this.label = kind == LinAnalysis.UnusedImportKind.SELECTIVE_ITEM
                ? "Remove unused imported symbol"
                : "Remove unused import";
    }

    @Override
    public @NotNull String getText() {
        return label;
    }

    @Override
    public @NotNull String getFamilyName() {
        return "Lin unused imports";
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile file) {
        return true;
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) throws IncorrectOperationException {
        if (editor == null) {
            return;
        }
        Document doc = editor.getDocument();
        int start = Math.max(0, Math.min(removeStart, doc.getTextLength()));
        int end = Math.max(start, Math.min(removeEnd, doc.getTextLength()));
        if (end > start) {
            doc.deleteString(start, end);
        }
    }
}
