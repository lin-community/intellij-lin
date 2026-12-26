package dev.linlang.lin;

import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.redhat.devtools.lsp4ij.LanguageServerManager;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public final class LinConfigurable implements Configurable {

    private @Nullable TextFieldWithBrowseButton executableField;
    private @Nullable JBLabel statusLabel;

    @Override
    public @Nls(capitalization = Nls.Capitalization.Title) String getDisplayName() {
        return "Lin";
    }

    @Override
    public @Nullable JComponent createComponent() {
        TextFieldWithBrowseButton field = new TextFieldWithBrowseButton();
        FileChooserDescriptor descriptor = new FileChooserDescriptor(true, false, false, false, false, false)
                .withTitle("Lin Executable")
                .withDescription("Select the lin executable");
        field.addBrowseFolderListener(null, descriptor);
        this.executableField = field;

        JBLabel status = new JBLabel();
        this.statusLabel = status;

        String hint = "<html>Leave empty to auto-detect in order:<br>"
                + "workspace <code>.lin/bin/lin</code> or <code>lin/.lin/bin/lin</code>, parent <code>lin/.lin/bin/lin</code>, "
                + "<code>$LIN_HOME</code> (or <code>toolchains/&lt;ver&gt;</code>), <code>~/.lin</code>, or <code>lin</code> on <code>PATH</code>.<br>"
                + "Saving automatically restarts <b>Lin Language Server</b> in all open projects.</html>";

        JPanel panel = FormBuilder.createFormBuilder()
                .addLabeledComponent(new JBLabel("Lin executable:"), field, 1, false)
                .addLabeledComponent(new JBLabel("Detected:"), status, 1, false)
                .addComponentToRightColumn(new JBLabel(hint), 1)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();

        refreshStatus(LinSettings.getInstance().getState().executablePath);
        return panel;
    }

    @Override
    public boolean isModified() {
        String fieldText = executableField == null ? "" : executableField.getText().trim();
        String saved = LinSettings.getInstance().getState().executablePath;
        return !Objects.equals(fieldText, saved == null ? "" : saved);
    }

    @Override
    public void apply() {
        String fieldText = executableField == null ? "" : executableField.getText().trim();
        LinSettings.getInstance().getState().executablePath = fieldText;
        refreshStatus(fieldText);
        restartLspServers();
    }

    @Override
    public void reset() {
        String saved = LinSettings.getInstance().getState().executablePath;
        String normalized = saved == null ? "" : saved;
        if (executableField != null) {
            executableField.setText(normalized);
        }
        refreshStatus(normalized);
    }

    @Override
    public void disposeUIResources() {
        executableField = null;
        statusLabel = null;
    }

    private void refreshStatus(@Nullable String configured) {
        JBLabel label = this.statusLabel;
        if (label == null) {
            return;
        }
        Project[] open = ProjectManager.getInstance().getOpenProjects();
        Project sample = open.length > 0 ? open[0] : null;
        String basePath = sample == null ? null : sample.getBasePath();
        String resolved = LinExecutable.resolve(
                configured,
                basePath,
                System.getProperty("user.home"),
                System.getenv("LIN_HOME"),
                System.getenv("PATH")
        );
        String source = detectSource(configured, resolved, basePath);
        String version = probeVersion(resolved);
        if (version != null) {
            label.setForeground(JBColor.foreground());
            label.setText(resolved + " (" + source + ") — " + version);
        } else {
            label.setForeground(JBColor.RED);
            label.setText(resolved + " (" + source + ") — executable not found or failed to run");
        }
    }

    private static void restartLspServers() {
        for (Project p : ProjectManager.getInstance().getOpenProjects()) {
            try {
                LanguageServerManager mgr = LanguageServerManager.getInstance(p);
                mgr.stop("linLsp");
                mgr.start("linLsp");
            } catch (Throwable ignored) {
                // LSP4IJ server may not be registered or active for this project.
            }
        }
    }

    private static @NotNull String detectSource(@Nullable String configured, @NotNull String resolved, @Nullable String basePath) {
        if (configured != null && !configured.trim().isEmpty()) {
            return "configured";
        }
        if (basePath != null && !basePath.isBlank()) {
            String normalizedBase = Paths.get(basePath).toAbsolutePath().normalize().toString();
            if (resolved.startsWith(normalizedBase + "/.lin/")) {
                return "workspace .lin";
            }
            if (resolved.startsWith(normalizedBase + "/lin/.lin/")) {
                return "workspace lin/";
            }
            if (resolved.contains("/lin/.lin/bin/")) {
                return "parent lin/";
            }
        }
        String linHome = System.getenv("LIN_HOME");
        if (linHome != null && !linHome.isBlank() && resolved.startsWith(Paths.get(linHome.trim()).toAbsolutePath().normalize().toString())) {
            return "$LIN_HOME";
        }
        String userHome = System.getProperty("user.home");
        if (userHome != null && !userHome.isBlank() && resolved.startsWith(Paths.get(userHome).resolve(".lin").toAbsolutePath().normalize().toString())) {
            return "~/.lin";
        }
        if (resolved.equals(LinExecutable.binName())) {
            return "fallback";
        }
        return "PATH";
    }

    private static @Nullable String probeVersion(@NotNull String executable) {
        try {
            if (executable.contains("/") || executable.contains("\\")) {
                if (!Files.isRegularFile(Paths.get(executable))) {
                    return null;
                }
            }
            ProcessBuilder pb = new ProcessBuilder(executable, "--version");
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            boolean finished = proc.waitFor(2, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return null;
            }
            if (proc.exitValue() != 0) {
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = proc.getInputStream()) {
                byte[] buf = new byte[512];
                int n;
                while ((n = in.read(buf)) >= 0 && out.size() < 4096) {
                    out.write(buf, 0, n);
                }
            }
            String line = out.toString(StandardCharsets.UTF_8).trim();
            int nl = line.indexOf('\n');
            if (nl >= 0) {
                line = line.substring(0, nl).trim();
            }
            return line.isEmpty() ? null : line;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
