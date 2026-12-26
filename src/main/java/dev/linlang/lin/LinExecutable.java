package dev.linlang.lin;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Discovers the {@code lin} executable in the following order:
 * <ol>
 *   <li>Explicit path configured in Settings | Tools | Lin</li>
 *   <li>Workspace {@code .lin/bin/lin(.exe)} and {@code lin/.lin/bin/lin(.exe)}</li>
 *   <li>Up to 3 ancestor directories containing {@code lin/.lin/bin/lin(.exe)}</li>
 *   <li>{@code $LIN_HOME/bin}, {@code $LIN_HOME/.lin/bin}, or {@code $LIN_HOME/toolchains/<ver>/bin}</li>
 *   <li>{@code ~/.lin/bin} or {@code ~/.lin/toolchains/<ver>/bin}</li>
 *   <li>{@code PATH} entries</li>
 *   <li>Bare {@code lin} / {@code lin.exe} fallback</li>
 * </ol>
 *
 * <p>Resolved file paths are canonicalized to their real target because {@code lin lsp} locates
 * {@code std/} and {@code core/} relative to its own binary directory.</p>
 */
public final class LinExecutable {

    private static final String BIN_NAME = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .contains("win") ? "lin.exe" : "lin";

    private static final Pattern SEMVER_PATTERN = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)(?:-(.+))?$");
    private static final int MAX_PARENT_DEPTH = 3;

    private LinExecutable() {
    }

    public static @NotNull String resolve(@Nullable Project project) {
        String configured = LinSettings.getInstance().getState().executablePath;
        String basePath = project == null ? null : project.getBasePath();
        String userHome = System.getProperty("user.home");
        String linHome = System.getenv("LIN_HOME");
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isBlank()) {
            pathEnv = System.getenv("Path");
        }
        return resolve(configured, basePath, userHome, linHome, pathEnv);
    }

    static @NotNull String resolve(
            @Nullable String configured,
            @Nullable String basePath,
            @Nullable String userHome,
            @Nullable String linHome,
            @Nullable String pathEnv
    ) {
        String trimmed = configured == null ? "" : configured.trim();
        if (!trimmed.isEmpty()) {
            return canonicalize(Paths.get(trimmed));
        }

        for (Path dir : workspaceCandidateDirs(basePath)) {
            Path candidate = dir.resolve(".lin").resolve("bin").resolve(BIN_NAME);
            if (Files.isRegularFile(candidate)) {
                return canonicalize(candidate);
            }
        }

        String envLinHome = linHome == null ? "" : linHome.trim();
        if (!envLinHome.isEmpty()) {
            String found = resolveInLinHome(Paths.get(envLinHome), true);
            if (found != null) {
                return found;
            }
        }

        if (userHome != null && !userHome.isBlank()) {
            String found = resolveInLinHome(Paths.get(userHome).resolve(".lin"), false);
            if (found != null) {
                return found;
            }
        }

        String onPath = findOnPath(pathEnv);
        if (onPath != null) {
            return onPath;
        }

        return BIN_NAME;
    }

    static @NotNull String binName() {
        return BIN_NAME;
    }

    private static @NotNull List<Path> workspaceCandidateDirs(@Nullable String basePath) {
        Set<Path> dirs = new LinkedHashSet<>();
        if (basePath != null && !basePath.isBlank()) {
            Path root = Paths.get(basePath);
            dirs.add(root);
            dirs.add(root.resolve("lin"));
            Path parent = root.getParent();
            int depth = 0;
            while (parent != null && depth < MAX_PARENT_DEPTH) {
                dirs.add(parent.resolve("lin"));
                parent = parent.getParent();
                depth++;
            }
        }
        return new ArrayList<>(dirs);
    }

    private static @Nullable String resolveInLinHome(@NotNull Path linHome, boolean checkDevSubdir) {
        Path directBin = linHome.resolve("bin").resolve(BIN_NAME);
        if (Files.isRegularFile(directBin)) {
            return canonicalize(directBin);
        }
        if (checkDevSubdir) {
            Path devBin = linHome.resolve(".lin").resolve("bin").resolve(BIN_NAME);
            if (Files.isRegularFile(devBin)) {
                return canonicalize(devBin);
            }
        }

        Path toolchainsDir = linHome.resolve("toolchains");
        Path defaultFile = linHome.resolve("default_toolchain");
        if (Files.isRegularFile(defaultFile)) {
            String defVer = readTrimmed(defaultFile);
            if (isSafeToolchainName(defVer)) {
                Path defBin = toolchainsDir.resolve(defVer).resolve("bin").resolve(BIN_NAME);
                if (Files.isRegularFile(defBin)) {
                    return canonicalize(defBin);
                }
            }
        }

        if (Files.isDirectory(toolchainsDir)) {
            List<String> versions = listSubdirNames(toolchainsDir);
            versions.sort(LinExecutable::compareSemverDesc);
            for (String ver : versions) {
                Path tcBin = toolchainsDir.resolve(ver).resolve("bin").resolve(BIN_NAME);
                if (Files.isRegularFile(tcBin)) {
                    return canonicalize(tcBin);
                }
            }
        }
        return null;
    }

    private static @Nullable String findOnPath(@Nullable String pathEnv) {
        if (pathEnv == null || pathEnv.isBlank()) {
            return null;
        }
        String[] entries = pathEnv.split(Pattern.quote(File.pathSeparator));
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            try {
                Path candidate = Paths.get(entry).resolve(BIN_NAME);
                if (Files.isRegularFile(candidate)) {
                    return canonicalize(candidate);
                }
            } catch (RuntimeException ignored) {
                // Skip malformed PATH entries.
            }
        }
        return null;
    }

    private static boolean isSafeToolchainName(@NotNull String name) {
        return !name.isEmpty()
                && !name.equals(".")
                && !name.equals("..")
                && name.indexOf('/') < 0
                && name.indexOf('\\') < 0;
    }

    private static @NotNull String readTrimmed(@NotNull Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static @NotNull List<String> listSubdirNames(@NotNull Path dir) {
        List<String> names = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .forEach(names::add);
        } catch (Exception ignored) {
            // Unreadable toolchains directory.
        }
        return names;
    }

    private static @NotNull String canonicalize(@NotNull Path path) {
        try {
            return path.toRealPath().toString();
        } catch (Exception ignored) {
            return path.toAbsolutePath().normalize().toString();
        }
    }

    private record Semver(int major, int minor, int patch, @NotNull String pre) {
    }

    private static @Nullable Semver parseSemver(@NotNull String name) {
        Matcher matcher = SEMVER_PATTERN.matcher(name);
        if (!matcher.matches()) {
            return null;
        }
        try {
            int major = Integer.parseInt(matcher.group(1));
            int minor = Integer.parseInt(matcher.group(2));
            int patch = Integer.parseInt(matcher.group(3));
            String pre = matcher.group(4) == null ? "" : matcher.group(4);
            return new Semver(major, minor, patch, pre);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int compareSemverDesc(@NotNull String a, @NotNull String b) {
        Semver va = parseSemver(a);
        Semver vb = parseSemver(b);
        if (va != null && vb != null) {
            int cmp = Comparator.comparingInt(Semver::major)
                    .thenComparingInt(Semver::minor)
                    .thenComparingInt(Semver::patch)
                    .compare(vb, va);
            if (cmp != 0) {
                return cmp;
            }
            if (!va.pre().equals(vb.pre())) {
                if (va.pre().isEmpty()) {
                    return -1;
                }
                if (vb.pre().isEmpty()) {
                    return 1;
                }
                return vb.pre().compareTo(va.pre());
            }
            return 0;
        }
        if (va != null) {
            return -1;
        }
        if (vb != null) {
            return 1;
        }
        return b.compareTo(a);
    }
}
