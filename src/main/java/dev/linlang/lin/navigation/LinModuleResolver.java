package dev.linlang.lin.navigation;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Pure Java {@link Path}-based resolver for Lin sysroot, {@code lin.toml}, {@code lin.lock},
 * {@code import} paths and selective symbols, {@code @Embed} assets, and {@code prelude} built-ins.
 */
public final class LinModuleResolver {

    public record ResolvedTarget(@NotNull Path path, int line) {
        public ResolvedTarget(@NotNull Path path) {
            this(path, 0);
        }
    }

    public record DepEntry(
            @NotNull String alias,
            @Nullable String pkg,
            @Nullable String version,
            @Nullable String path,
            int line
    ) {
    }

    public record GeneratorEntry(
            @Nullable String path,
            @Nullable String entry,
            @NotNull List<String> inputs,
            int line
    ) {
    }

    public record TomlInfo(
            @Nullable String packageName,
            @NotNull String entry,
            @NotNull Map<String, DepEntry> dependencies,
            @NotNull List<GeneratorEntry> generators
    ) {
    }

    public record LockPackage(
            @NotNull String name,
            @Nullable String pkg,
            @Nullable String version,
            @Nullable String path,
            @Nullable String source,
            @Nullable String git,
            @Nullable String rev,
            @Nullable String subdir,
            int line
    ) {
        public LockPackage(
                @NotNull String name,
                @Nullable String version,
                @Nullable String path,
                @Nullable String source,
                int line
        ) {
            this(name, null, version, path, source, null, null, null, line);
        }
    }

    private static final Pattern SEMVER_PATTERN = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)(?:-(.+))?$");
    private static final Pattern DECL_LINE_PATTERN = Pattern.compile(
            "^\\s*(?:(?:pub|internal)\\s+)?(?:fun|struct|enum|trait|type|const|let|var)\\s+(`?[\\p{L}_][\\p{L}\\p{N}_]*`?)(?![\\p{L}\\p{N}_])"
    );
    private static final Pattern DEF_HEADER_PATTERN = Pattern.compile("^\\s*(?:pub\\s+|internal\\s+)?def\\b");
    private static final Pattern METHOD_DECL_PATTERN = Pattern.compile(
            "\\bfun\\s+([\\p{L}_][\\p{L}\\p{N}_]*)\\s*[\\[(]"
    );
    private static final Pattern INLINE_KV_PATTERN = Pattern.compile(
            "([A-Za-z0-9_-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')"
    );
    private static final Pattern QUOTED_STRING_PATTERN = Pattern.compile("\"([^\"]*)\"|'([^']*)'");
    private static final Pattern WINDOWS_DRIVE_PATTERN = Pattern.compile("^[A-Za-z]:");

    private LinModuleResolver() {
    }

    public static @Nullable Path findPackageRoot(@Nullable Path startDir) {
        Path cur = startDir;
        int depth = 0;
        while (cur != null && depth < 16) {
            if (Files.isRegularFile(cur.resolve("lin.toml"))) {
                return cur;
            }
            cur = cur.getParent();
            depth++;
        }
        return null;
    }

    public static @Nullable Path resolveSysroot(@Nullable String executablePath, @Nullable String linHome) {
        if (linHome != null && !linHome.isBlank()) {
            Path lh = Paths.get(linHome.trim());
            Path found = findSysrootUpwards(lh, 2);
            if (found != null) {
                return found;
            }
        }
        if (executablePath != null && !executablePath.isBlank()) {
            Path exe = Paths.get(executablePath.trim());
            try {
                exe = exe.toRealPath();
            } catch (Exception ignored) {
                exe = exe.toAbsolutePath().normalize();
            }
            Path parent = exe.getParent();
            Path found = findSysrootUpwards(parent, 4);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static @Nullable Path findSysrootUpwards(@Nullable Path start, int maxDepth) {
        Path cur = start;
        int depth = 0;
        while (cur != null && depth <= maxDepth) {
            if (hasSysrootDirs(cur)) {
                return cur;
            }
            cur = cur.getParent();
            depth++;
        }
        return null;
    }

    private static boolean hasSysrootDirs(@NotNull Path dir) {
        return Files.isDirectory(dir.resolve("std")) || Files.isDirectory(dir.resolve("core"));
    }

    public static @NotNull TomlInfo parseLinToml(@NotNull Path tomlFile) {
        try {
            return parseLinToml(Files.readString(tomlFile, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            return new TomlInfo(null, "src", Map.of(), List.of());
        }
    }

    public static @NotNull TomlInfo parseLinToml(@NotNull String content) {
        String[] lines = content.split("\\r?\\n", -1);
        String section = "";
        String pkgName = null;
        String entry = "src";
        Map<String, DepEntry> deps = new LinkedHashMap<>();
        List<GeneratorEntry> generators = new ArrayList<>();

        String genPath = null;
        String genEntry = null;
        List<String> genInputs = new ArrayList<>();
        int genLine = 0;
        boolean inGen = false;
        boolean collectingInputs = false;

        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String stripped = stripTomlComment(lines[i]).trim();
            if (stripped.isEmpty()) {
                continue;
            }

            if (collectingInputs) {
                extractQuotedStrings(stripped, genInputs);
                if (stripped.indexOf(']') >= 0) {
                    collectingInputs = false;
                }
                continue;
            }

            if (stripped.startsWith("[[") && stripped.endsWith("]]")) {
                if (inGen) {
                    generators.add(new GeneratorEntry(genPath, genEntry, List.copyOf(genInputs), genLine));
                    genPath = null;
                    genEntry = null;
                    genInputs.clear();
                }
                section = stripped.substring(2, stripped.length() - 2).trim();
                inGen = "generators".equals(section);
                if (inGen) {
                    genLine = lineNo;
                }
                continue;
            }
            if (stripped.startsWith("[") && stripped.endsWith("]")) {
                if (inGen) {
                    generators.add(new GeneratorEntry(genPath, genEntry, List.copyOf(genInputs), genLine));
                    genPath = null;
                    genEntry = null;
                    genInputs.clear();
                    inGen = false;
                }
                section = stripped.substring(1, stripped.length() - 1).trim();
                continue;
            }

            int eq = findTomlEquals(stripped);
            if (eq < 0) {
                continue;
            }
            String key = unquoteToml(stripped.substring(0, eq).trim());
            String value = stripped.substring(eq + 1).trim();

            if ("package".equals(section)) {
                if ("name".equals(key)) {
                    pkgName = unquoteToml(value);
                } else if ("entry".equals(key)) {
                    String e = unquoteToml(value);
                    if (!e.isEmpty()) {
                        entry = e;
                    }
                }
            } else if (isDepsSection(section)) {
                DepEntry dep = parseDepEntry(key, value, lineNo);
                deps.put(key, dep);
            } else if (inGen) {
                if ("path".equals(key)) {
                    genPath = unquoteToml(value);
                } else if ("entry".equals(key)) {
                    genEntry = unquoteToml(value);
                } else if ("inputs".equals(key)) {
                    extractQuotedStrings(value, genInputs);
                    if (value.indexOf('[') >= 0 && value.indexOf(']') < 0) {
                        collectingInputs = true;
                    }
                }
            }
        }

        if (inGen) {
            generators.add(new GeneratorEntry(genPath, genEntry, List.copyOf(genInputs), genLine));
        }

        return new TomlInfo(pkgName, entry, deps, generators);
    }

    public static @NotNull List<LockPackage> parseLinLock(@NotNull Path lockFile) {
        try {
            return parseLinLock(Files.readString(lockFile, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            return List.of();
        }
    }

    public static @NotNull List<LockPackage> parseLinLock(@NotNull String content) {
        String[] lines = content.split("\\r?\\n", -1);
        List<LockPackage> result = new ArrayList<>();
        boolean inPkg = false;
        String name = null;
        String pkg = null;
        String version = null;
        String path = null;
        String source = null;
        String git = null;
        String rev = null;
        String subdir = null;
        int line = 0;

        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String stripped = stripTomlComment(lines[i]).trim();
            if (stripped.isEmpty()) {
                continue;
            }
            if (stripped.startsWith("[[") && stripped.endsWith("]]")) {
                if (inPkg && name != null) {
                    result.add(new LockPackage(name, pkg, version, path, source, git, rev, subdir, line));
                }
                String sec = stripped.substring(2, stripped.length() - 2).trim();
                inPkg = "package".equals(sec);
                name = null;
                pkg = null;
                version = null;
                path = null;
                source = null;
                git = null;
                rev = null;
                subdir = null;
                line = lineNo;
                continue;
            }
            if (stripped.startsWith("[") && stripped.endsWith("]")) {
                if (inPkg && name != null) {
                    result.add(new LockPackage(name, pkg, version, path, source, git, rev, subdir, line));
                }
                inPkg = false;
                name = null;
                pkg = null;
                version = null;
                path = null;
                source = null;
                git = null;
                rev = null;
                subdir = null;
                continue;
            }
            if (!inPkg) {
                continue;
            }
            int eq = findTomlEquals(stripped);
            if (eq < 0) {
                continue;
            }
            String key = unquoteToml(stripped.substring(0, eq).trim());
            String value = unquoteToml(stripped.substring(eq + 1).trim());
            switch (key) {
                case "name" -> {
                    name = value;
                    line = lineNo;
                }
                case "pkg" -> pkg = value;
                case "version" -> version = value;
                case "path" -> path = value;
                case "source" -> source = value;
                case "git" -> git = value;
                case "rev" -> rev = value;
                case "subdir" -> subdir = value;
                default -> {
                }
            }
        }
        if (inPkg && name != null) {
            result.add(new LockPackage(name, pkg, version, path, source, git, rev, subdir, line));
        }
        return result;
    }

    public static @Nullable ResolvedTarget resolveDependency(
            @NotNull Path pkgRoot,
            @Nullable String explicitPath,
            @Nullable String pkgCoord,
            @Nullable String userHome
    ) {
        return resolveDependency(pkgRoot, explicitPath, pkgCoord, null, null, userHome);
    }

    public static @Nullable ResolvedTarget resolveDependency(
            @NotNull Path pkgRoot,
            @Nullable String explicitPath,
            @Nullable String pkgCoord,
            @Nullable String executablePath,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        // 1. Explicit path dependency
        if (explicitPath != null && !explicitPath.isBlank()) {
            try {
                Path resolved = pkgRoot.resolve(explicitPath.trim()).normalize();
                ResolvedTarget local = toTomlOrDirTarget(resolved);
                if (local != null) {
                    return local;
                }
            } catch (InvalidPathException ignored) {
                // Ignore malformed explicit path.
            }
        }

        if (pkgCoord == null || pkgCoord.isBlank()) {
            return null;
        }
        String coord = pkgCoord.trim();
        String owner = null;
        String name = coord;
        int slash = coord.indexOf('/');
        if (slash > 0 && slash < coord.length() - 1) {
            owner = coord.substring(0, slash);
            name = coord.substring(slash + 1);
        }

        // Read lockfile once so we can infer owner/name/host/rev/version and fall back to lock line.
        Path lockFile = pkgRoot.resolve("lin.lock");
        List<LockPackage> locks = Files.isRegularFile(lockFile) ? parseLinLock(lockFile) : List.of();
        LockPackage matchingLock = findLockEntry(locks, coord, name);
        if (owner == null && matchingLock != null) {
            String[] inferred = inferOwnerAndName(matchingLock);
            if (inferred != null) {
                owner = inferred[0];
                name = inferred[1];
            }
        }
        String lockSubdir = matchingLock != null ? matchingLock.subdir() : null;

        Path parent = pkgRoot.getParent();
        // 2. Sibling workspace layouts: ../<name> and ../showcase/<name>
        if (parent != null && isSafeSegment(name)) {
            Path sibling = parent.resolve(name);
            ResolvedTarget t = toTomlTargetWithSubdir(sibling, lockSubdir);
            if (t != null) {
                return t;
            }
            Path showcaseSibling = parent.resolve("showcase").resolve(name);
            t = toTomlTargetWithSubdir(showcaseSibling, lockSubdir);
            if (t != null) {
                return t;
            }
        }

        // 3. Project-local legacy .lin/deps/<owner>/<name> or .lin/deps/<name>
        Path depsDir = pkgRoot.resolve(".lin").resolve("deps");
        if (owner != null && isSafeSegment(owner) && isSafeSegment(name)) {
            ResolvedTarget t = toTomlTargetWithSubdir(depsDir.resolve(owner).resolve(name), lockSubdir);
            if (t != null) {
                return t;
            }
        }
        if (isSafeSegment(name)) {
            ResolvedTarget t = toTomlTargetWithSubdir(depsDir.resolve(name), lockSubdir);
            if (t != null) {
                return t;
            }
        }

        // 4. Global read-only package cache (0.22.0 3-level <host>/<owner>/<repo>/<rev> and legacy 2-level <owner>/<name>/<ver>)
        if (owner != null && isSafeSegment(owner) && isSafeSegment(name)) {
            String lockedHost = matchingLock != null ? extractGitHost(matchingLock.git()) : null;
            String lockedRev = matchingLock != null && matchingLock.rev() != null && isSafeSegment(matchingLock.rev())
                    ? matchingLock.rev() : null;
            String lockedVer = matchingLock != null && matchingLock.version() != null && isSafeSegment(matchingLock.version())
                    ? matchingLock.version() : null;

            for (Path cacheRoot : collectPkgCacheRoots(executablePath, linHome, userHome)) {
                if (!Files.isDirectory(cacheRoot)) {
                    continue;
                }
                // 4a. 0.22.0 3-level: <cacheRoot>/<host>/<owner>/<repo>/<rev>/lin.toml
                ResolvedTarget threeLevel = resolveThreeLevelCache(
                        cacheRoot, lockedHost, owner, name, lockedRev, lockedVer, lockSubdir
                );
                if (threeLevel != null) {
                    return threeLevel;
                }
                // 4b. Legacy 2-level: <cacheRoot>/<owner>/<name>/<ver>/lin.toml
                ResolvedTarget twoLevel = resolveTwoLevelCache(
                        cacheRoot, owner, name, lockedVer, lockedRev, lockSubdir
                );
                if (twoLevel != null) {
                    return twoLevel;
                }
            }
        }

        // 5. Fallback to matching [[package]] entry line in lin.lock
        if (matchingLock != null && Files.isRegularFile(lockFile)) {
            return new ResolvedTarget(lockFile, matchingLock.line());
        }
        return null;
    }

    private static @NotNull List<Path> collectPkgCacheRoots(
            @Nullable String executablePath,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        Set<Path> roots = new LinkedHashSet<>();
        if (linHome != null && !linHome.isBlank()) {
            try {
                Path lh = Paths.get(linHome.trim()).toAbsolutePath().normalize();
                roots.add(lh.resolve("cache").resolve("pkg"));
                roots.add(lh.resolve(".lin").resolve("cache").resolve("pkg"));
            } catch (InvalidPathException ignored) {
                // Skip invalid LIN_HOME.
            }
        }
        Path sysroot = resolveSysroot(executablePath, linHome);
        if (sysroot != null) {
            Path normSysroot = sysroot.toAbsolutePath().normalize();
            roots.add(normSysroot.resolve("cache").resolve("pkg"));
            roots.add(normSysroot.resolve(".lin").resolve("cache").resolve("pkg"));
            Path sysParent = normSysroot.getParent();
            if (sysParent != null && sysParent.getFileName() != null
                    && "toolchains".equals(sysParent.getFileName().toString())
                    && sysParent.getParent() != null) {
                roots.add(sysParent.getParent().resolve("cache").resolve("pkg"));
            }
        }
        if (userHome != null && !userHome.isBlank()) {
            try {
                Path uh = Paths.get(userHome.trim()).toAbsolutePath().normalize();
                roots.add(uh.resolve(".lin").resolve("cache").resolve("pkg"));
            } catch (InvalidPathException ignored) {
                // Skip invalid userHome.
            }
        }
        return new ArrayList<>(roots);
    }

    private static @Nullable ResolvedTarget resolveThreeLevelCache(
            @NotNull Path cacheRoot,
            @Nullable String preferredHost,
            @NotNull String owner,
            @NotNull String name,
            @Nullable String lockedRev,
            @Nullable String lockedVer,
            @Nullable String subdir
    ) {
        List<String> hosts = new ArrayList<>();
        if (preferredHost != null && isSafeSegment(preferredHost)) {
            hosts.add(preferredHost);
        }
        List<String> discovered = listSubdirNames(cacheRoot);
        discovered.sort(String::compareTo);
        for (String h : discovered) {
            if (!hosts.contains(h) && isSafeSegment(h)) {
                hosts.add(h);
            }
        }
        for (String host : hosts) {
            Path pkgDir = cacheRoot.resolve(host).resolve(owner).resolve(name);
            if (!Files.isDirectory(pkgDir)) {
                continue;
            }
            if (lockedRev != null) {
                ResolvedTarget exact = toTomlTargetWithSubdir(pkgDir.resolve(lockedRev), subdir);
                if (exact != null) {
                    return exact;
                }
            }
            if (lockedVer != null) {
                ResolvedTarget ver = toTomlTargetWithSubdir(pkgDir.resolve(lockedVer), subdir);
                if (ver != null) {
                    return ver;
                }
            }
            List<String> revs = listSubdirNames(pkgDir);
            revs.sort(LinModuleResolver::compareSemverDesc);
            for (String rev : revs) {
                ResolvedTarget target = toTomlTargetWithSubdir(pkgDir.resolve(rev), subdir);
                if (target != null) {
                    return target;
                }
            }
        }
        return null;
    }

    private static @Nullable ResolvedTarget resolveTwoLevelCache(
            @NotNull Path cacheRoot,
            @NotNull String owner,
            @NotNull String name,
            @Nullable String lockedVer,
            @Nullable String lockedRev,
            @Nullable String subdir
    ) {
        Path cachePkgDir = cacheRoot.resolve(owner).resolve(name);
        if (!Files.isDirectory(cachePkgDir)) {
            return null;
        }
        if (lockedVer != null) {
            ResolvedTarget lockedTarget = toTomlTargetWithSubdir(cachePkgDir.resolve(lockedVer), subdir);
            if (lockedTarget != null) {
                return lockedTarget;
            }
        }
        if (lockedRev != null) {
            ResolvedTarget revTarget = toTomlTargetWithSubdir(cachePkgDir.resolve(lockedRev), subdir);
            if (revTarget != null) {
                return revTarget;
            }
        }
        List<String> versions = listSubdirNames(cachePkgDir);
        versions.sort(LinModuleResolver::compareSemverDesc);
        for (String ver : versions) {
            ResolvedTarget verTarget = toTomlTargetWithSubdir(cachePkgDir.resolve(ver), subdir);
            if (verTarget != null) {
                return verTarget;
            }
        }
        return null;
    }

    private static @Nullable String[] inferOwnerAndName(@NotNull LockPackage lp) {
        if (lp.pkg() != null) {
            int slash = lp.pkg().indexOf('/');
            if (slash > 0 && slash < lp.pkg().length() - 1) {
                return new String[]{lp.pkg().substring(0, slash), lp.pkg().substring(slash + 1)};
            }
        }
        if (lp.git() != null) {
            String g = lp.git().trim();
            if (g.endsWith(".git")) {
                g = g.substring(0, g.length() - 4);
            }
            while (g.endsWith("/")) {
                g = g.substring(0, g.length() - 1);
            }
            int colon = g.indexOf(':');
            if (!g.contains("://") && colon > 0 && colon < g.length() - 1) {
                g = g.substring(colon + 1);
            }
            int lastSlash = g.lastIndexOf('/');
            if (lastSlash > 0 && lastSlash < g.length() - 1) {
                int prevSlash = g.lastIndexOf('/', lastSlash - 1);
                String repo = g.substring(lastSlash + 1);
                String owner = prevSlash >= 0 ? g.substring(prevSlash + 1, lastSlash) : g.substring(0, lastSlash);
                if (isSafeSegment(owner) && isSafeSegment(repo)) {
                    return new String[]{owner, repo};
                }
            }
        }
        return null;
    }

    static @Nullable String extractGitHost(@Nullable String gitUrl) {
        if (gitUrl == null) {
            return null;
        }
        String s = gitUrl.trim();
        if (s.isEmpty()) {
            return null;
        }
        String rest;
        int schemeIdx = s.indexOf("://");
        if (schemeIdx > 0) {
            rest = s.substring(schemeIdx + 3);
            int atIdx = rest.indexOf('@');
            int slashIdx = rest.indexOf('/');
            if (atIdx >= 0 && (slashIdx < 0 || atIdx < slashIdx)) {
                rest = rest.substring(atIdx + 1);
            }
            slashIdx = rest.indexOf('/');
            if (slashIdx >= 0) {
                rest = rest.substring(0, slashIdx);
            }
        } else if (s.contains("@") && s.contains(":")) {
            int atIdx = s.indexOf('@');
            int colonIdx = s.indexOf(':', atIdx + 1);
            if (colonIdx <= atIdx + 1) {
                return null;
            }
            rest = s.substring(atIdx + 1, colonIdx);
        } else {
            return null;
        }
        int portIdx = rest.indexOf(':');
        if (portIdx >= 0) {
            rest = rest.substring(0, portIdx);
        }
        String host = rest.toLowerCase(Locale.ROOT).trim();
        if (host.isEmpty() || host.startsWith(".") || host.startsWith("-") || !isSafeSegment(host)) {
            return null;
        }
        for (int i = 0; i < host.length(); i++) {
            char ch = host.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '.' || ch == '-';
            if (!ok) {
                return null;
            }
        }
        return host;
    }

    public static @Nullable ResolvedTarget resolveImport(
            @NotNull Path currentFile,
            @NotNull String importPath,
            @Nullable String executablePath,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        String clean = importPath.trim();
        if (clean.isEmpty()) {
            return null;
        }
        String[] parts = clean.split("\\.");
        if (parts.length == 0) {
            return null;
        }
        for (String p : parts) {
            if (!isSafeSegment(p)) {
                return null;
            }
        }
        String head = parts[0];

        // 1. std.* / core.* from sysroot
        if ("std".equals(head) || "core".equals(head)) {
            Path sysroot = resolveSysroot(executablePath, linHome);
            if (sysroot != null) {
                Path target = joinSegments(sysroot, parts, 0);
                ResolvedTarget r = toModuleTarget(target, parts[parts.length - 1]);
                if (r != null) {
                    return r;
                }
            }
        }

        Path pkgRoot = findPackageRoot(currentFile.getParent());
        if (pkgRoot != null) {
            TomlInfo toml = parseLinToml(pkgRoot.resolve("lin.toml"));

            // 2. Self package import
            if (toml.packageName() != null && matchesPackageName(head, toml.packageName())) {
                Path entryDir = pkgRoot.resolve(toml.entry());
                ResolvedTarget r = resolveModuleInBase(entryDir, parts, 1);
                if (r != null) {
                    return r;
                }
                r = resolveModuleInBase(pkgRoot, parts, 1);
                if (r != null) {
                    return r;
                }
            }

            // 3. Dependency alias or package name
            DepEntry dep = findDepForHead(toml.dependencies(), head);
            if (dep != null) {
                String coord = dep.pkg() != null ? dep.pkg() : dep.alias();
                ResolvedTarget depTarget = resolveDependency(
                        pkgRoot, dep.path(), coord, executablePath, linHome, userHome
                );
                if (depTarget != null && depTarget.path().getFileName() != null
                        && "lin.toml".equals(depTarget.path().getFileName().toString())) {
                    Path depRoot = depTarget.path().getParent();
                    if (depRoot != null) {
                        TomlInfo depToml = parseLinToml(depTarget.path());
                        ResolvedTarget r = resolveModuleInBase(depRoot.resolve(depToml.entry()), parts, 1);
                        if (r != null) {
                            return r;
                        }
                        r = resolveModuleInBase(depRoot, parts, 1);
                        if (r != null) {
                            return r;
                        }
                        return depTarget;
                    }
                }
            }

            // 4. Direct module under package entry or package root
            ResolvedTarget r = resolveModuleInBase(pkgRoot.resolve(toml.entry()), parts, 0);
            if (r != null) {
                return r;
            }
            r = resolveModuleInBase(pkgRoot, parts, 0);
            if (r != null) {
                return r;
            }
        }

        // 5. Relative to current file directory
        Path currentDir = currentFile.getParent();
        if (currentDir != null) {
            return resolveModuleInBase(currentDir, parts, 0);
        }
        return null;
    }

    public static @Nullable ResolvedTarget resolveImportSymbol(@NotNull Path modulePathOrDir, @NotNull String symbol) {
        if (symbol.isEmpty()) {
            return null;
        }
        if (Files.isRegularFile(modulePathOrDir)) {
            int line = findDeclarationLine(modulePathOrDir, symbol);
            if (line > 0) {
                return new ResolvedTarget(modulePathOrDir, line);
            }
            return null;
        }
        if (Files.isDirectory(modulePathOrDir)) {
            for (Path file : listLinFilesSorted(modulePathOrDir, true)) {
                int line = findDeclarationLine(file, symbol);
                if (line > 0) {
                    return new ResolvedTarget(file, line);
                }
            }
        }
        return null;
    }

    public static @Nullable ResolvedTarget resolveEmbed(@NotNull Path currentFile, @NotNull String rawPath) {
        String trimmed = rawPath.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        // Reject absolute paths
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || WINDOWS_DRIVE_PATTERN.matcher(trimmed).find()) {
            return null;
        }
        // Reject `..` traversal anywhere in the path
        String[] rawSegments = trimmed.split("[/\\\\]");
        List<String> safeSegments = new ArrayList<>();
        for (String seg : rawSegments) {
            if (seg.equals("..")) {
                return null;
            }
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            // Stop at first glob segment to jump to static prefix directory
            if (isGlobSegment(seg)) {
                break;
            }
            safeSegments.add(seg);
        }
        Path baseDir = currentFile.getParent();
        if (baseDir == null) {
            return null;
        }
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path candidate = normalizedBase;
        for (String seg : safeSegments) {
            candidate = candidate.resolve(seg);
        }
        candidate = candidate.normalize();
        if (!candidate.startsWith(normalizedBase)) {
            return null;
        }
        if (Files.exists(candidate)) {
            return new ResolvedTarget(candidate, 0);
        }
        return null;
    }

    public static @Nullable ResolvedTarget resolvePreludeSymbol(
            @NotNull String symbol,
            @Nullable String executablePath,
            @Nullable String linHome
    ) {
        if (symbol.isEmpty()) {
            return null;
        }
        Path sysroot = resolveSysroot(executablePath, linHome);
        if (sysroot == null) {
            return null;
        }
        Path[] preludes = new Path[]{
                sysroot.resolve("core").resolve("prelude").resolve("prelude.lin"),
                sysroot.resolve("std").resolve("prelude").resolve("prelude.lin")
        };
        for (Path prelude : preludes) {
            if (Files.isRegularFile(prelude)) {
                int line = findDeclarationLine(prelude, symbol);
                if (line > 0) {
                    return new ResolvedTarget(prelude, line);
                }
            }
        }
        return null;
    }

    /**
     * Collects method names declared inside {@code def ... { ... fun Method(...) ... }} blocks
     * in the given module directory or file. Used to conservatively avoid flagging extension-method imports.
     */
    public static @NotNull Set<String> collectExtensionMethods(@NotNull Path modulePathOrDir) {
        Set<String> methods = new HashSet<>();
        List<Path> files = Files.isRegularFile(modulePathOrDir)
                ? List.of(modulePathOrDir)
                : (Files.isDirectory(modulePathOrDir) ? listLinFilesSorted(modulePathOrDir, true) : List.of());
        for (Path file : files) {
            try {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                collectExtensionMethodsFromText(content, methods);
            } catch (IOException ignored) {
                // Skip unreadable files.
            }
        }
        return methods;
    }

    static void collectExtensionMethodsFromText(@NotNull String content, @NotNull Set<String> out) {
        String[] lines = content.split("\\r?\\n", -1);
        boolean inDef = false;
        int braceDepth = 0;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("//")) {
                continue;
            }
            if (!inDef) {
                if (DEF_HEADER_PATTERN.matcher(trimmed).find()) {
                    inDef = true;
                    braceDepth = countBraceDelta(trimmed);
                }
                continue;
            }
            if (braceDepth == 1) {
                Matcher m = METHOD_DECL_PATTERN.matcher(trimmed);
                if (m.find()) {
                    out.add(m.group(1));
                }
            }
            braceDepth += countBraceDelta(trimmed);
            if (braceDepth <= 0) {
                inDef = false;
                braceDepth = 0;
            }
        }
    }

    /**
     * Resolves a go-to-declaration target from a line/column inside {@code lin.toml} or {@code lin.lock}.
     */
    public static @Nullable ResolvedTarget resolveConfigTarget(
            @NotNull Path configFile,
            int lineIndex,
            int columnIndex,
            @Nullable String executablePath,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        Path fileNamePath = configFile.getFileName();
        Path pkgRoot = configFile.getParent();
        if (fileNamePath == null || pkgRoot == null) {
            return null;
        }
        String fileName = fileNamePath.toString();
        String content;
        try {
            content = Files.readString(configFile, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return null;
        }
        if ("lin.toml".equals(fileName)) {
            return resolveLinTomlTarget(pkgRoot, content, lineIndex, columnIndex, executablePath, linHome, userHome);
        }
        if ("lin.lock".equals(fileName)) {
            return resolveLinLockTarget(pkgRoot, content, lineIndex, executablePath, linHome, userHome);
        }
        return null;
    }

    private static @Nullable ResolvedTarget resolveLinTomlTarget(
            @NotNull Path pkgRoot,
            @NotNull String content,
            int lineIndex,
            int columnIndex,
            @Nullable String executablePath,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        String[] lines = content.split("\\r?\\n", -1);
        if (lineIndex < 0 || lineIndex >= lines.length) {
            return null;
        }
        String section = "";
        String activeArrayKey = null;
        for (int i = 0; i < lineIndex; i++) {
            String stripped = stripTomlComment(lines[i]).trim();
            if (stripped.startsWith("[[") && stripped.endsWith("]]")) {
                section = stripped.substring(2, stripped.length() - 2).trim();
                activeArrayKey = null;
            } else if (stripped.startsWith("[") && stripped.endsWith("]")) {
                section = stripped.substring(1, stripped.length() - 1).trim();
                activeArrayKey = null;
            } else if (activeArrayKey != null) {
                if (stripped.contains("]")) {
                    activeArrayKey = null;
                }
            } else {
                int eq = findTomlEquals(stripped);
                if (eq >= 0) {
                    String k = unquoteToml(stripped.substring(0, eq).trim());
                    String v = stripped.substring(eq + 1).trim();
                    if (v.startsWith("[") && !v.contains("]")) {
                        activeArrayKey = k;
                    }
                }
            }
        }

        String rawLine = lines[lineIndex];
        String stripped = stripTomlComment(rawLine).trim();
        if (stripped.isEmpty() || stripped.startsWith("[")) {
            return null;
        }

        if ("package".equals(section) || "bin".equals(section) || "spec".equals(section)) {
            int eq = findTomlEquals(stripped);
            if (eq >= 0) {
                String key = unquoteToml(stripped.substring(0, eq).trim());
                if ("entry".equals(key)) {
                    String entry = unquoteToml(stripped.substring(eq + 1).trim());
                    return resolveEntryTarget(pkgRoot, entry);
                }
            }
            return null;
        }

        if (isDepsSection(section)) {
            int eq = findTomlEquals(stripped);
            if (eq < 0) {
                return null;
            }
            String key = unquoteToml(stripped.substring(0, eq).trim());
            String value = stripped.substring(eq + 1).trim();
            DepEntry dep = parseDepEntry(key, value, lineIndex + 1);
            String coord = dep.pkg() != null ? dep.pkg() : dep.alias();
            return resolveDependency(pkgRoot, dep.path(), coord, executablePath, linHome, userHome);
        }

        if ("features".equals(section)) {
            String picked = pickQuotedValueAt(rawLine, stripped, columnIndex, activeArrayKey != null);
            if (picked == null || picked.isBlank()) {
                return null;
            }
            TomlInfo toml = parseLinToml(content);
            if (picked.startsWith("dep:")) {
                String depName = picked.substring(4).trim();
                return resolveDepByName(pkgRoot, toml, depName, executablePath, linHome, userHome);
            }
            int slash = picked.indexOf('/');
            if (slash > 0) {
                String depName = picked.substring(0, slash).trim();
                ResolvedTarget depTarget = resolveDepByName(pkgRoot, toml, depName, executablePath, linHome, userHome);
                if (depTarget != null) {
                    return depTarget;
                }
            }
            int featureLine = findFeatureDefinitionLine(lines, picked);
            if (featureLine > 0) {
                return new ResolvedTarget(pkgRoot.resolve("lin.toml"), featureLine);
            }
            return resolveDepByName(pkgRoot, toml, picked, executablePath, linHome, userHome);
        }

        if ("audit".equals(section)) {
            String effectiveKey = activeArrayKey;
            if (effectiveKey == null) {
                int eq = findTomlEquals(stripped);
                if (eq >= 0) {
                    effectiveKey = unquoteToml(stripped.substring(0, eq).trim());
                }
            }
            if ("deny_unsafe_deps".equals(effectiveKey) || "allow_extern".equals(effectiveKey)) {
                String picked = pickQuotedValueAt(rawLine, stripped, columnIndex, activeArrayKey != null);
                if (picked != null && !picked.isBlank()) {
                    TomlInfo toml = parseLinToml(content);
                    ResolvedTarget depTarget = resolveDepByName(pkgRoot, toml, picked, executablePath, linHome, userHome);
                    if (depTarget != null) {
                        return depTarget;
                    }
                    return resolveDependency(pkgRoot, null, picked, executablePath, linHome, userHome);
                }
            }
            return null;
        }

        if ("registries".equals(section) || section.startsWith("registries.")) {
            int eq = findTomlEquals(stripped);
            if (eq < 0) {
                return null;
            }
            String value = stripped.substring(eq + 1).trim();
            String candidate = null;
            if (value.startsWith("{")) {
                Matcher m = INLINE_KV_PATTERN.matcher(value);
                while (m.find()) {
                    String k = m.group(1);
                    String v = m.group(2) != null ? m.group(2) : m.group(3);
                    if ("path".equals(k)) {
                        candidate = v;
                        break;
                    }
                    if ("index".equals(k) && candidate == null) {
                        candidate = v;
                    }
                }
            } else {
                candidate = unquoteToml(value);
            }
            return resolveLocalRegistryTarget(pkgRoot, candidate);
        }

        if ("generators".equals(section)) {
            if ("inputs".equals(activeArrayKey)) {
                String picked = stringAtColumn(rawLine, columnIndex);
                if (picked != null) {
                    return resolveGlobOrPath(pkgRoot, picked);
                }
                return null;
            }
            int eq = findTomlEquals(stripped);
            if (eq < 0) {
                return null;
            }
            String key = unquoteToml(stripped.substring(0, eq).trim());
            String value = stripped.substring(eq + 1).trim();
            if ("path".equals(key) || "entry".equals(key)) {
                return resolveGlobOrPath(pkgRoot, unquoteToml(value));
            }
            if ("inputs".equals(key)) {
                String picked = stringAtColumn(rawLine, columnIndex);
                if (picked != null) {
                    return resolveGlobOrPath(pkgRoot, picked);
                }
                List<String> items = new ArrayList<>();
                extractQuotedStrings(value, items);
                if (!items.isEmpty()) {
                    return resolveGlobOrPath(pkgRoot, items.get(0));
                }
            }
        }
        return null;
    }

    private static @Nullable String pickQuotedValueAt(
            @NotNull String rawLine,
            @NotNull String stripped,
            int columnIndex,
            boolean inContinuation
    ) {
        if (inContinuation) {
            return stringAtColumn(rawLine, columnIndex);
        }
        int eq = findTomlEquals(rawLine);
        if (eq < 0) {
            return null;
        }
        String rhsRaw = rawLine.substring(eq + 1);
        int rhsCol = Math.max(0, columnIndex - (eq + 1));
        String picked = stringAtColumn(rhsRaw, rhsCol);
        if (picked != null) {
            return picked;
        }
        int strippedEq = findTomlEquals(stripped);
        if (strippedEq >= 0) {
            List<String> items = new ArrayList<>();
            extractQuotedStrings(stripped.substring(strippedEq + 1), items);
            if (!items.isEmpty()) {
                return items.get(0);
            }
        }
        return null;
    }

    private static int findFeatureDefinitionLine(@NotNull String[] lines, @NotNull String featureName) {
        String section = "";
        for (int i = 0; i < lines.length; i++) {
            String stripped = stripTomlComment(lines[i]).trim();
            if (stripped.startsWith("[[") && stripped.endsWith("]]")) {
                section = stripped.substring(2, stripped.length() - 2).trim();
                continue;
            }
            if (stripped.startsWith("[") && stripped.endsWith("]")) {
                section = stripped.substring(1, stripped.length() - 1).trim();
                continue;
            }
            if ("features".equals(section)) {
                int eq = findTomlEquals(stripped);
                if (eq >= 0) {
                    String key = unquoteToml(stripped.substring(0, eq).trim());
                    if (featureName.equals(key)) {
                        return i + 1;
                    }
                }
            }
        }
        return 0;
    }

    private static @Nullable ResolvedTarget resolveDepByName(
            @NotNull Path pkgRoot,
            @NotNull TomlInfo toml,
            @NotNull String name,
            @Nullable String executablePath,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        DepEntry dep = findDepForHead(toml.dependencies(), name);
        if (dep == null) {
            return null;
        }
        String coord = dep.pkg() != null ? dep.pkg() : dep.alias();
        return resolveDependency(pkgRoot, dep.path(), coord, executablePath, linHome, userHome);
    }

    private static @Nullable ResolvedTarget resolveLocalRegistryTarget(@NotNull Path pkgRoot, @Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("ssh://") || lower.startsWith("git://")
                || lower.startsWith("git@")) {
            return null;
        }
        try {
            Path resolved = pkgRoot.resolve(trimmed).normalize();
            return toTomlOrDirTarget(resolved);
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    private static @Nullable ResolvedTarget resolveLinLockTarget(
            @NotNull Path pkgRoot,
            @NotNull String content,
            int lineIndex,
            @Nullable String executablePath,
            @Nullable String linHome,
            @Nullable String userHome
    ) {
        String[] lines = content.split("\\r?\\n", -1);
        if (lineIndex < 0 || lineIndex >= lines.length) {
            return null;
        }
        // Find enclosing [[package]] block bounds
        int start = lineIndex;
        while (start >= 0) {
            String s = stripTomlComment(lines[start]).trim();
            if (s.startsWith("[")) {
                break;
            }
            start--;
        }
        if (start < 0 || !"[[package]]".equals(stripTomlComment(lines[start]).trim())) {
            return null;
        }
        int end = lineIndex + 1;
        while (end < lines.length) {
            String s = stripTomlComment(lines[end]).trim();
            if (s.startsWith("[")) {
                break;
            }
            end++;
        }

        String name = null;
        String pkg = null;
        String path = null;
        String source = null;
        for (int i = start + 1; i < end; i++) {
            String s = stripTomlComment(lines[i]).trim();
            int eq = findTomlEquals(s);
            if (eq < 0) {
                continue;
            }
            String k = unquoteToml(s.substring(0, eq).trim());
            String v = unquoteToml(s.substring(eq + 1).trim());
            if ("name".equals(k)) {
                name = v;
            } else if ("pkg".equals(k)) {
                pkg = v;
            } else if ("path".equals(k)) {
                path = v;
            } else if ("source".equals(k)) {
                source = v;
            }
        }

        String cur = stripTomlComment(lines[lineIndex]).trim();
        int curEq = findTomlEquals(cur);
        if (curEq < 0) {
            return null;
        }
        String curKey = unquoteToml(cur.substring(0, curEq).trim());
        String curVal = unquoteToml(cur.substring(curEq + 1).trim());
        String coord = (pkg != null && !pkg.isBlank()) ? pkg : name;

        if ("path".equals(curKey)) {
            return resolveDependency(pkgRoot, curVal, null, executablePath, linHome, userHome);
        }
        if ("source".equals(curKey)) {
            String localPath = curVal.startsWith("path+") ? curVal.substring(5) : null;
            if (localPath != null) {
                return resolveDependency(pkgRoot, localPath, null, executablePath, linHome, userHome);
            }
            return resolveDependency(pkgRoot, path, coord, executablePath, linHome, userHome);
        }
        if ("name".equals(curKey) || "pkg".equals(curKey) || "version".equals(curKey)
                || "rev".equals(curKey) || "git".equals(curKey)) {
            String localPath = path;
            if (localPath == null && source != null && source.startsWith("path+")) {
                localPath = source.substring(5);
            }
            return resolveDependency(pkgRoot, localPath, coord, executablePath, linHome, userHome);
        }
        return null;
    }

    private static @Nullable ResolvedTarget resolveEntryTarget(@NotNull Path pkgRoot, @NotNull String entry) {
        if (entry.isEmpty()) {
            return null;
        }
        Path p = pkgRoot.resolve(entry).normalize();
        if (Files.isRegularFile(p)) {
            return new ResolvedTarget(p, 0);
        }
        if (Files.isDirectory(p)) {
            Path main = p.resolve("main.lin");
            if (Files.isRegularFile(main)) {
                return new ResolvedTarget(main, 0);
            }
            return new ResolvedTarget(p, 0);
        }
        return null;
    }

    private static @Nullable ResolvedTarget resolveGlobOrPath(@NotNull Path pkgRoot, @NotNull String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || WINDOWS_DRIVE_PATTERN.matcher(trimmed).find()) {
            return null;
        }
        String[] segs = trimmed.split("[/\\\\]");
        Path candidate = pkgRoot.normalize();
        for (String seg : segs) {
            if (seg.isEmpty() || ".".equals(seg)) {
                continue;
            }
            if (isGlobSegment(seg)) {
                break;
            }
            candidate = candidate.resolve(seg);
        }
        candidate = candidate.normalize();
        if (!candidate.startsWith(pkgRoot.normalize())) {
            return null;
        }
        return Files.exists(candidate) ? new ResolvedTarget(candidate, 0) : null;
    }

    private static @Nullable String stringAtColumn(@NotNull String line, int column) {
        Matcher m = QUOTED_STRING_PATTERN.matcher(line);
        String first = null;
        while (m.find()) {
            String val = m.group(1) != null ? m.group(1) : m.group(2);
            if (first == null) {
                first = val;
            }
            if (column >= m.start() && column <= m.end()) {
                return val;
            }
        }
        return first;
    }

    private static @Nullable ResolvedTarget resolveModuleInBase(@NotNull Path base, @NotNull String[] parts, int fromIndex) {
        Path target = joinSegments(base, parts, fromIndex);
        String lastSeg = fromIndex < parts.length ? parts[parts.length - 1] : base.getFileName().toString();
        return toModuleTarget(target, lastSeg);
    }

    private static @NotNull Path joinSegments(@NotNull Path base, @NotNull String[] parts, int fromIndex) {
        Path cur = base;
        for (int i = fromIndex; i < parts.length; i++) {
            cur = cur.resolve(parts[i]);
        }
        return cur;
    }

    private static @Nullable ResolvedTarget toModuleTarget(@NotNull Path path, @NotNull String lastSeg) {
        Path asFile = path.resolveSibling(path.getFileName() + ".lin");
        if (Files.isRegularFile(path) && path.toString().endsWith(".lin")) {
            return new ResolvedTarget(path, 0);
        }
        if (Files.isRegularFile(asFile)) {
            return new ResolvedTarget(asFile, 0);
        }
        if (Files.isDirectory(path)) {
            Path sameName = path.resolve(lastSeg + ".lin");
            if (Files.isRegularFile(sameName)) {
                return new ResolvedTarget(sameName, 0);
            }
            List<Path> nonTests = listLinFilesSorted(path, true);
            if (!nonTests.isEmpty()) {
                return new ResolvedTarget(nonTests.get(0), 0);
            }
            List<Path> all = listLinFilesSorted(path, false);
            if (!all.isEmpty()) {
                return new ResolvedTarget(all.get(0), 0);
            }
            return new ResolvedTarget(path, 0);
        }
        return null;
    }

    private static @Nullable ResolvedTarget toTomlTarget(@NotNull Path dir) {
        Path toml = dir.resolve("lin.toml");
        if (Files.isRegularFile(toml)) {
            return new ResolvedTarget(toml, 0);
        }
        return null;
    }

    private static @Nullable ResolvedTarget toTomlTargetWithSubdir(@NotNull Path dir, @Nullable String subdir) {
        if (subdir != null && !subdir.isBlank()) {
            String[] segs = subdir.trim().split("[/\\\\]");
            boolean safe = true;
            Path sub = dir;
            for (String seg : segs) {
                if (seg.isEmpty() || ".".equals(seg)) {
                    continue;
                }
                if (!isSafeSegment(seg)) {
                    safe = false;
                    break;
                }
                sub = sub.resolve(seg);
            }
            if (safe) {
                ResolvedTarget subTarget = toTomlTarget(sub);
                if (subTarget != null) {
                    return subTarget;
                }
            }
        }
        return toTomlTarget(dir);
    }

    private static @Nullable ResolvedTarget toTomlOrDirTarget(@NotNull Path target) {
        if (Files.isRegularFile(target)) {
            return new ResolvedTarget(target, 0);
        }
        Path toml = target.resolve("lin.toml");
        if (Files.isRegularFile(toml)) {
            return new ResolvedTarget(toml, 0);
        }
        if (Files.isDirectory(target)) {
            return new ResolvedTarget(target, 0);
        }
        return null;
    }

    private static @Nullable DepEntry findDepForHead(@NotNull Map<String, DepEntry> deps, @NotNull String head) {
        DepEntry exact = deps.get(head);
        if (exact != null) {
            return exact;
        }
        for (DepEntry d : deps.values()) {
            String coord = d.pkg() != null ? d.pkg() : d.alias();
            if (matchesPackageName(head, coord)) {
                return d;
            }
        }
        return null;
    }

    private static boolean matchesPackageName(@NotNull String head, @NotNull String pkgName) {
        if (head.equals(pkgName)) {
            return true;
        }
        int slash = pkgName.lastIndexOf('/');
        String shortName = slash >= 0 ? pkgName.substring(slash + 1) : pkgName;
        if (head.equals(shortName)) {
            return true;
        }
        return head.equals(shortName.replace('-', '_'));
    }

    private static @Nullable LockPackage findLockEntry(@NotNull List<LockPackage> locks, @NotNull String coord, @NotNull String shortName) {
        for (LockPackage lp : locks) {
            if (coord.equals(lp.pkg()) || coord.equals(lp.name())) {
                return lp;
            }
        }
        for (LockPackage lp : locks) {
            if (lp.pkg() != null && matchesPackageName(shortName, lp.pkg())) {
                return lp;
            }
            if (matchesPackageName(shortName, lp.name())) {
                return lp;
            }
        }
        return null;
    }

    /**
     * Resolves a {@code fun}/{@code struct}/{@code enum}/{@code trait} name declared in a {@code .lins}
     * spec file to its matching declaration in sibling {@code .lin} files within the same directory.
     */
    public static @Nullable ResolvedTarget findSiblingLinDeclaration(
            @NotNull Path specFile,
            @NotNull String symbol,
            @Nullable String receiverType
    ) {
        String cleanSymbol = stripBackticks(symbol);
        if (cleanSymbol.isEmpty()) {
            return null;
        }
        Path dir = specFile.getParent();
        if (dir == null || !Files.isDirectory(dir)) {
            return null;
        }
        List<Path> siblings = listLinFilesSorted(dir, true);
        if (siblings.size() > 128) {
            siblings = siblings.subList(0, 128);
        }
        String cleanRecv = receiverType == null ? null : stripBackticks(receiverType);
        if (cleanRecv != null && !cleanRecv.isEmpty()) {
            for (Path sibling : siblings) {
                int line = findMethodDeclarationLine(sibling, cleanRecv, cleanSymbol);
                if (line > 0) {
                    return new ResolvedTarget(sibling, line);
                }
            }
        }
        for (Path sibling : siblings) {
            int line = findDeclarationLine(sibling, cleanSymbol);
            if (line > 0) {
                return new ResolvedTarget(sibling, line);
            }
        }
        return null;
    }

    public static int findDeclarationLine(@NotNull Path file, @NotNull String symbol) {
        String cleanTarget = stripBackticks(symbol);
        if (cleanTarget.isEmpty()) {
            return 0;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                Matcher m = DECL_LINE_PATTERN.matcher(line);
                if (m.find() && cleanTarget.equals(stripBackticks(m.group(1)))) {
                    return i + 1;
                }
            }
        } catch (IOException ignored) {
            // Unreadable file.
        }
        return 0;
    }

    private static int findMethodDeclarationLine(@NotNull Path file, @NotNull String receiverType, @NotNull String methodName) {
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            boolean inMatchingDef = false;
            int braceDepth = 0;
            for (int i = 0; i < lines.size(); i++) {
                String trimmed = lines.get(i).trim();
                if (trimmed.startsWith("//")) {
                    continue;
                }
                if (!inMatchingDef) {
                    if (DEF_HEADER_PATTERN.matcher(trimmed).find() && containsWordBeforeBrace(trimmed, receiverType)) {
                        inMatchingDef = true;
                        braceDepth = countBraceDelta(trimmed);
                    }
                    continue;
                }
                if (braceDepth == 1) {
                    Matcher m = DECL_LINE_PATTERN.matcher(trimmed);
                    if (m.find() && methodName.equals(stripBackticks(m.group(1)))) {
                        return i + 1;
                    }
                }
                braceDepth += countBraceDelta(trimmed);
                if (braceDepth <= 0) {
                    inMatchingDef = false;
                    braceDepth = 0;
                }
            }
        } catch (IOException ignored) {
            // Unreadable file.
        }
        return 0;
    }

    private static boolean containsWordBeforeBrace(@NotNull String line, @NotNull String word) {
        int brace = line.indexOf('{');
        String head = brace >= 0 ? line.substring(0, brace) : line;
        int idx = 0;
        while ((idx = head.indexOf(word, idx)) >= 0) {
            boolean leftOk = idx == 0 || !Character.isJavaIdentifierPart(head.charAt(idx - 1));
            int after = idx + word.length();
            boolean rightOk = after >= head.length() || !Character.isJavaIdentifierPart(head.charAt(after));
            if (leftOk && rightOk) {
                return true;
            }
            idx = after;
        }
        return false;
    }

    private static @NotNull String stripBackticks(@NotNull String ident) {
        if (ident.length() >= 2 && ident.startsWith("`") && ident.endsWith("`")) {
            return ident.substring(1, ident.length() - 1);
        }
        return ident;
    }

    private static @NotNull List<Path> listLinFilesSorted(@NotNull Path dir, boolean excludeTests) {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.endsWith(".lin") && (!excludeTests || !n.endsWith("_test.lin"));
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(out::add);
        } catch (IOException ignored) {
            // Skip unreadable directory.
        }
        return out;
    }

    private static @NotNull List<String> listSubdirNames(@NotNull Path dir) {
        List<String> out = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .forEach(out::add);
        } catch (IOException ignored) {
            // Skip unreadable directory.
        }
        return out;
    }

    private static boolean isDepsSection(@NotNull String section) {
        return "dependencies".equals(section)
                || "dev-dependencies".equals(section)
                || section.endsWith(".dependencies")
                || section.endsWith(".dev-dependencies");
    }

    private static @NotNull DepEntry parseDepEntry(@NotNull String alias, @NotNull String value, int lineNo) {
        String pkg = null;
        String version = null;
        String path = null;
        if (value.startsWith("{")) {
            Matcher m = INLINE_KV_PATTERN.matcher(value);
            while (m.find()) {
                String k = m.group(1);
                String v = m.group(2) != null ? m.group(2) : m.group(3);
                switch (k) {
                    case "pkg" -> pkg = v;
                    case "version" -> version = v;
                    case "path" -> path = v;
                    default -> {
                    }
                }
            }
        } else {
            version = unquoteToml(value);
        }
        return new DepEntry(alias, pkg, version, path, lineNo);
    }

    private static @NotNull String stripTomlComment(@NotNull String line) {
        boolean inDouble = false;
        boolean inSingle = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && inDouble && i + 1 < line.length()) {
                i++;
                continue;
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '#' && !inDouble && !inSingle) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static int findTomlEquals(@NotNull String line) {
        boolean inDouble = false;
        boolean inSingle = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && inDouble && i + 1 < line.length()) {
                i++;
                continue;
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '=' && !inDouble && !inSingle) {
                return i;
            }
        }
        return -1;
    }

    private static @NotNull String unquoteToml(@NotNull String s) {
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static void extractQuotedStrings(@NotNull String text, @NotNull List<String> out) {
        Matcher m = QUOTED_STRING_PATTERN.matcher(text);
        while (m.find()) {
            out.add(m.group(1) != null ? m.group(1) : m.group(2));
        }
    }

    private static boolean isGlobSegment(@NotNull String seg) {
        return seg.indexOf('*') >= 0 || seg.indexOf('?') >= 0 || seg.indexOf('[') >= 0 || seg.indexOf('{') >= 0;
    }

    private static boolean isSafeSegment(@NotNull String seg) {
        return !seg.isEmpty()
                && !".".equals(seg)
                && !"..".equals(seg)
                && seg.indexOf('/') < 0
                && seg.indexOf('\\') < 0;
    }

    private static int countBraceDelta(@NotNull String line) {
        boolean inStr = false;
        int delta = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && inStr && i + 1 < line.length()) {
                i++;
                continue;
            }
            if (c == '"') {
                inStr = !inStr;
            } else if (!inStr) {
                if (c == '{') {
                    delta++;
                } else if (c == '}') {
                    delta--;
                }
            }
        }
        return delta;
    }

    private record Semver(int major, int minor, int patch, @NotNull String pre) {
    }

    private static @Nullable Semver parseSemver(@NotNull String name) {
        Matcher matcher = SEMVER_PATTERN.matcher(name);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return new Semver(
                    Integer.parseInt(matcher.group(1)),
                    Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3)),
                    matcher.group(4) == null ? "" : matcher.group(4)
            );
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
