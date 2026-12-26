package dev.linlang.lin;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.openapi.project.Project;
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class LinLanguageServer extends OSProcessStreamConnectionProvider {

    public LinLanguageServer(@NotNull Project project) {
        String executable = LinExecutable.resolve(project);
        GeneralCommandLine commandLine = new GeneralCommandLine(executable, "lsp")
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE);
        String basePath = project.getBasePath();
        if (basePath != null && !basePath.isBlank()) {
            Path dir = Paths.get(basePath);
            if (Files.isDirectory(dir)) {
                commandLine.withWorkDirectory(basePath);
            }
        }
        setCommandLine(commandLine);
    }
}
