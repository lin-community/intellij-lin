package dev.linlang.lin.run;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.filters.RegexpFilter;
import com.intellij.execution.filters.TextConsoleBuilder;
import com.intellij.execution.filters.TextConsoleBuilderFactory;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessHandlerFactory;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.execution.ui.RunContentDescriptor;
import com.intellij.execution.ui.RunContentManager;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import dev.linlang.lin.LinExecutable;
import dev.linlang.lin.navigation.LinModuleResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Executes {@code lin} CLI commands ({@code run}, {@code test}, {@code bench}) in the IDE Run tool window
 * with clickable {@code file.lin:line:col} links via {@link RegexpFilter}.
 */
public final class LinCommandRunner {

    private static final String FILE_LINE_COL_REGEX =
            RegexpFilter.FILE_PATH_MACROS + ":" + RegexpFilter.LINE_MACROS + "(?::" + RegexpFilter.COLUMN_MACROS + ")?";

    private LinCommandRunner() {
    }

    public static void run(
            @NotNull Project project,
            @NotNull VirtualFile file,
            @NotNull String title,
            @NotNull String... args
    ) {
        String exe = LinExecutable.resolve(project);
        Path workDir = resolveWorkDir(file);

        GeneralCommandLine commandLine = new GeneralCommandLine(exe)
                .withParameters(args)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE);
        if (workDir != null && Files.isDirectory(workDir)) {
            commandLine.withWorkDirectory(workDir.toFile());
        }

        try {
            ProcessHandler handler = ProcessHandlerFactory.getInstance().createColoredProcessHandler(commandLine);
            ProcessTerminatedListener.attach(handler);

            TextConsoleBuilder builder = TextConsoleBuilderFactory.getInstance().createBuilder(project);
            builder.addFilter(new RegexpFilter(project, FILE_LINE_COL_REGEX));
            ConsoleView console = builder.getConsole();
            console.attachToProcess(handler);

            RunContentDescriptor descriptor = new RunContentDescriptor(
                    console,
                    handler,
                    console.getComponent(),
                    title
            );
            RunContentManager.getInstance(project).showRunContent(
                    DefaultRunExecutor.getRunExecutorInstance(),
                    descriptor
            );
            handler.startNotify();
        } catch (ExecutionException ex) {
            NotificationGroupManager.getInstance()
                    .getNotificationGroup("Lin")
                    .createNotification("Failed to run lin command", ex.getMessage(), NotificationType.ERROR)
                    .notify(project);
        }
    }

    public static @Nullable Path resolveWorkDir(@NotNull VirtualFile file) {
        VirtualFile parent = file.isDirectory() ? file : file.getParent();
        if (parent == null) {
            return null;
        }
        Path startDir = Paths.get(parent.getPath());
        Path pkgRoot = LinModuleResolver.findPackageRoot(startDir);
        return pkgRoot != null ? pkgRoot : startDir;
    }
}
