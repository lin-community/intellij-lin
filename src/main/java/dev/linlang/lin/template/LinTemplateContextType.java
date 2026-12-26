package dev.linlang.lin.template;

import com.intellij.codeInsight.template.TemplateActionContext;
import com.intellij.codeInsight.template.TemplateContextType;
import dev.linlang.lin.psi.LinFile;
import org.jetbrains.annotations.NotNull;

public final class LinTemplateContextType extends TemplateContextType {

    public LinTemplateContextType() {
        super("Lin");
    }

    @Override
    public boolean isInContext(@NotNull TemplateActionContext templateActionContext) {
        return templateActionContext.getFile() instanceof LinFile;
    }
}
