package dev.linlang.lin.run;

import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.icons.AllIcons;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import dev.linlang.lin.lexer.LinTokenTypes;
import dev.linlang.lin.psi.LinFile;
import dev.linlang.lin.spec.LinSpecFile;
import dev.linlang.lin.spec.LinSpecTokenTypes;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * Adds gutter run actions on leaf tokens for:
 * <ul>
 *   <li>{@code fun Main()} → {@code lin run <file_or_pkg>}</li>
 *   <li>{@code @Test fun Name} → {@code lin test --filter <Name>}</li>
 *   <li>{@code @Bench fun Name} → {@code lin bench --filter <Name>}</li>
 *   <li>{@code .lins}: {@code spec module} and {@code fun} contracts → {@code lin spec verify}</li>
 * </ul>
 */
public final class LinRunLineMarkerContributor extends RunLineMarkerContributor implements DumbAware {

    private enum Kind {
        MAIN,
        TEST,
        BENCH
    }

    @Override
    public @Nullable Info getInfo(@NotNull PsiElement element) {
        ASTNode node = element.getNode();
        if (node == null) {
            return null;
        }
        // Must be a leaf token.
        if (element.getFirstChild() != null) {
            return null;
        }
        PsiFile file = element.getContainingFile();
        if (file instanceof LinSpecFile) {
            return getSpecInfo(element, node, file);
        }
        if (!(file instanceof LinFile)) {
            return null;
        }
        if (node.getElementType() != LinTokenTypes.IDENTIFIER) {
            return null;
        }
        VirtualFile vf = file.getVirtualFile();
        if (vf == null || !vf.isInLocalFileSystem()) {
            return null;
        }

        PsiElement prev = PsiTreeUtil.prevVisibleLeaf(element);
        if (prev == null || prev.getNode().getElementType() != LinTokenTypes.KEYWORD || !"fun".equals(prev.getText())) {
            return null;
        }

        String name = element.getText();
        if (name == null || name.isEmpty()) {
            return null;
        }

        Kind kind = classify(prev, name);
        if (kind == null) {
            return null;
        }

        Icon icon = AllIcons.RunConfigurations.TestState.Run;
        String tooltip = switch (kind) {
            case MAIN -> "Run Main";
            case TEST -> "Run Test '" + name + "'";
            case BENCH -> "Run Bench '" + name + "'";
        };
        AnAction action = new AnAction(tooltip, tooltip, icon) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                Project project = file.getProject();
                switch (kind) {
                    case MAIN -> LinCommandRunner.run(project, vf, "Run " + name, "run", vf.getPath());
                    case TEST -> LinCommandRunner.run(project, vf, "Test " + name, "test", "--filter", name);
                    case BENCH -> LinCommandRunner.run(project, vf, "Bench " + name, "bench", "--filter", name);
                }
            }
        };
        return new Info(icon, new AnAction[]{action}, e -> tooltip);
    }

    private static @Nullable Info getSpecInfo(@NotNull PsiElement element, @NotNull ASTNode node, @NotNull PsiFile file) {
        VirtualFile vf = file.getVirtualFile();
        if (vf == null || !vf.isInLocalFileSystem()) {
            return null;
        }
        IElementType type = node.getElementType();
        if (type == LinSpecTokenTypes.SPEC_KEYWORD && "spec".equals(element.getText())) {
            PsiElement next = PsiTreeUtil.nextVisibleLeaf(element);
            if (next != null
                    && next.getNode().getElementType() == LinSpecTokenTypes.SPEC_KEYWORD
                    && "module".equals(next.getText())) {
                return createSpecVerifyInfo(file, vf, "Verify Spec Module", "Spec Verify");
            }
            return null;
        }
        if (type == LinTokenTypes.IDENTIFIER) {
            PsiElement prev = PsiTreeUtil.prevVisibleLeaf(element);
            if (prev != null
                    && prev.getNode().getElementType() == LinTokenTypes.KEYWORD
                    && "fun".equals(prev.getText())) {
                String name = element.getText();
                if (name == null || name.isEmpty()) {
                    return null;
                }
                String displayName = name;
                PsiElement next = PsiTreeUtil.nextVisibleLeaf(element);
                if (next != null && next.getNode().getElementType() == LinTokenTypes.DOT) {
                    PsiElement method = PsiTreeUtil.nextVisibleLeaf(next);
                    if (method != null && method.getNode().getElementType() == LinTokenTypes.IDENTIFIER) {
                        displayName = name + "." + method.getText();
                    }
                }
                return createSpecVerifyInfo(file, vf, "Verify Spec '" + displayName + "'", "Spec Verify " + displayName);
            }
        }
        return null;
    }

    private static @NotNull Info createSpecVerifyInfo(
            @NotNull PsiFile file,
            @NotNull VirtualFile vf,
            @NotNull String tooltip,
            @NotNull String title
    ) {
        Icon icon = AllIcons.RunConfigurations.TestState.Run;
        AnAction action = new AnAction(tooltip, tooltip, icon) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                Project project = file.getProject();
                LinCommandRunner.run(project, vf, title, "spec", "verify");
            }
        };
        return new Info(icon, new AnAction[]{action}, e -> tooltip);
    }

    private static @Nullable Kind classify(@NotNull PsiElement funKeyword, @NotNull String fnName) {
        PsiElement cur = PsiTreeUtil.prevVisibleLeaf(funKeyword);
        // Walk backwards across visibility modifiers and preceding attributes on this declaration.
        int steps = 0;
        boolean sawTest = false;
        boolean sawBench = false;

        while (cur != null && steps < 32) {
            String text = cur.getText();
            if ("pub".equals(text) || "internal".equals(text)) {
                cur = PsiTreeUtil.prevVisibleLeaf(cur);
                steps++;
                continue;
            }
            // Skip attribute argument list `(...)`
            if (")".equals(text)) {
                int depth = 1;
                cur = PsiTreeUtil.prevVisibleLeaf(cur);
                while (cur != null && depth > 0 && steps < 64) {
                    if (")".equals(cur.getText())) {
                        depth++;
                    } else if ("(".equals(cur.getText())) {
                        depth--;
                    }
                    cur = PsiTreeUtil.prevVisibleLeaf(cur);
                    steps++;
                }
                continue;
            }
            if (cur.getNode().getElementType() == LinTokenTypes.IDENTIFIER) {
                PsiElement maybeAt = PsiTreeUtil.prevVisibleLeaf(cur);
                if (maybeAt != null && "@".equals(maybeAt.getText())) {
                    if ("Test".equals(text)) {
                        sawTest = true;
                    } else if ("Bench".equals(text)) {
                        sawBench = true;
                    }
                    cur = PsiTreeUtil.prevVisibleLeaf(maybeAt);
                    steps += 2;
                    continue;
                }
            }
            break;
        }

        if (sawTest) {
            return Kind.TEST;
        }
        if (sawBench) {
            return Kind.BENCH;
        }
        if ("Main".equals(fnName)) {
            return Kind.MAIN;
        }
        return null;
    }
}
