package dev.linlang.lin.navigation;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class LinModuleResolverTest {

    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void parsesLinTomlAndLinLock() {
        String toml = """
                [package]
                name = "my-app"
                entry = "lib"

                [dependencies]
                local_foo = { path = "../foo" }
                "lin-community/bytes" = ">=0.3.5"
                schema = { pkg = "lin-community/json-schema", version = ">=0.1.2" }

                [dev-dependencies]
                dev_pkg = { path = "../dev" }

                [[generators]]
                path = "tools/gen"
                entry = "gen/main.lin"
                inputs = [
                    "proto/*.proto",
                    "extra.proto"
                ]
                """;
        LinModuleResolver.TomlInfo info = LinModuleResolver.parseLinToml(toml);
        assertEquals("my-app", info.packageName());
        assertEquals("lib", info.entry());
        assertEquals(4, info.dependencies().size());
        assertEquals("../foo", info.dependencies().get("local_foo").path());
        assertEquals("lin-community/json-schema", info.dependencies().get("schema").pkg());
        assertEquals(1, info.generators().size());
        assertEquals("gen/main.lin", info.generators().get(0).entry());
        assertEquals(2, info.generators().get(0).inputs().size());

        String lock = """
                [[package]]
                name = "lin-community/bytes"
                version = "0.3.6"
                source = "registry"

                [[package]]
                name = "local_foo"
                path = "../foo"
                """;
        var locks = LinModuleResolver.parseLinLock(lock);
        assertEquals(2, locks.size());
        assertEquals("lin-community/bytes", locks.get(0).name());
        assertEquals("0.3.6", locks.get(0).version());
        assertEquals(2, locks.get(0).line());
        assertEquals("../foo", locks.get(1).path());
    }

    @Test
    public void dependencyLookupOrderPathSiblingShowcaseDepsCacheLock() throws IOException {
        Path ws = tmp.newFolder("ws").toPath();
        Path pkg = Files.createDirectories(ws.resolve("app"));
        Path home = tmp.newFolder("home").toPath();

        // 1. explicit path
        Path explicitDir = Files.createDirectories(ws.resolve("explicit-dep"));
        Path explicitToml = Files.writeString(explicitDir.resolve("lin.toml"), "[package]\nname=\"e\"\n");
        var r1 = LinModuleResolver.resolveDependency(pkg, "../explicit-dep", "org/ignored", home.toString());
        assertNotNull(r1);
        assertEquals(explicitToml.normalize(), r1.path().normalize());

        // 2a. sibling ../<name>
        Path sibDir = Files.createDirectories(ws.resolve("bytes"));
        Path sibToml = Files.writeString(sibDir.resolve("lin.toml"), "[package]\nname=\"bytes\"\n");
        var r2a = LinModuleResolver.resolveDependency(pkg, null, "lin-community/bytes", home.toString());
        assertNotNull(r2a);
        assertEquals(sibToml.normalize(), r2a.path().normalize());

        // 2b. sibling ../showcase/<name>
        Path showDir = Files.createDirectories(ws.resolve("showcase").resolve("demo"));
        Path showToml = Files.writeString(showDir.resolve("lin.toml"), "[package]\nname=\"demo\"\n");
        var r2b = LinModuleResolver.resolveDependency(pkg, null, "lin-community/demo", home.toString());
        assertNotNull(r2b);
        assertEquals(showToml.normalize(), r2b.path().normalize());

        // 3. <pkg>/.lin/deps/<owner>/<name>
        Path localDep = Files.createDirectories(pkg.resolve(".lin/deps/acme/codec"));
        Path localDepToml = Files.writeString(localDep.resolve("lin.toml"), "[package]\nname=\"codec\"\n");
        var r3 = LinModuleResolver.resolveDependency(pkg, null, "acme/codec", home.toString());
        assertNotNull(r3);
        assertEquals(localDepToml.normalize(), r3.path().normalize());

        // 4. ~/.lin/cache/pkg/<owner>/<name>/<locked_ver>
        Path cacheV1 = Files.createDirectories(home.resolve(".lin/cache/pkg/acme/json/1.0.0"));
        Path cacheV2 = Files.createDirectories(home.resolve(".lin/cache/pkg/acme/json/2.0.0"));
        Path cacheV1Toml = Files.writeString(cacheV1.resolve("lin.toml"), "[package]\nname=\"json\"\n");
        Files.writeString(cacheV2.resolve("lin.toml"), "[package]\nname=\"json\"\n");
        Path lockFile = Files.writeString(pkg.resolve("lin.lock"),
                "[[package]]\nname = \"acme/json\"\nversion = \"1.0.0\"\n\n[[package]]\nname = \"acme/missing\"\nversion = \"0.1.0\"\n");
        var r4 = LinModuleResolver.resolveDependency(pkg, null, "acme/json", home.toString());
        assertNotNull(r4);
        assertEquals(cacheV1Toml.normalize(), r4.path().normalize());

        // 5. Fallback to lin.lock line
        var r5 = LinModuleResolver.resolveDependency(pkg, null, "acme/missing", home.toString());
        assertNotNull(r5);
        assertEquals(lockFile.normalize(), r5.path().normalize());
        assertEquals(6, r5.line());
    }

    @Test
    public void resolvesImportSelectiveSymbolAndPrelude() throws IOException {
        Path sysroot = tmp.newFolder("sysroot").toPath();
        Path stdOs = Files.createDirectories(sysroot.resolve("std/os"));
        Path osFile = Files.writeString(stdOs.resolve("os.lin"), "pub fun Getenv(k: String) -> String { \"\" }\n");
        Path preludeDir = Files.createDirectories(sysroot.resolve("core/prelude"));
        Path preludeFile = Files.writeString(preludeDir.resolve("prelude.lin"), "// header\npub struct String {}\n");

        Path pkg = tmp.newFolder("pkg").toPath();
        Files.writeString(pkg.resolve("lin.toml"), "[package]\nname = \"app\"\nentry = \"src\"\n");
        Path srcDir = Files.createDirectories(pkg.resolve("src"));
        Path mainFile = Files.writeString(srcDir.resolve("main.lin"), "import std.os { Getenv }\n");
        Path utilDir = Files.createDirectories(srcDir.resolve("util"));
        Path utilFile = Files.writeString(utilDir.resolve("helper.lin"), "pub fun Help() {}\n");

        var osMod = LinModuleResolver.resolveImport(mainFile, "std.os", null, sysroot.toString(), null);
        assertNotNull(osMod);
        assertEquals(osFile.normalize(), osMod.path().normalize());

        var osSym = LinModuleResolver.resolveImportSymbol(osMod.path(), "Getenv");
        assertNotNull(osSym);
        assertEquals(1, osSym.line());

        var selfMod = LinModuleResolver.resolveImport(mainFile, "app.util", null, sysroot.toString(), null);
        assertNotNull(selfMod);
        assertEquals(utilFile.normalize(), selfMod.path().normalize());

        var prelude = LinModuleResolver.resolvePreludeSymbol("String", null, sysroot.toString());
        assertNotNull(prelude);
        assertEquals(preludeFile.normalize(), prelude.path().normalize());
        assertEquals(2, prelude.line());
    }

    @Test
    public void resolvesEmbedAndRejectsAbsoluteOrTraversal() throws IOException {
        Path dir = tmp.newFolder("embed-pkg").toPath();
        Path file = Files.writeString(dir.resolve("main.lin"), "");
        Path assets = Files.createDirectories(dir.resolve("assets/icons"));
        Path icon = Files.writeString(assets.resolve("logo.svg"), "<svg/>");

        var exact = LinModuleResolver.resolveEmbed(file, "assets/icons/logo.svg");
        assertNotNull(exact);
        assertEquals(icon.toRealPath(), exact.path().toRealPath());

        var glob = LinModuleResolver.resolveEmbed(file, "assets/**/*.svg");
        assertNotNull(glob);
        assertEquals(dir.resolve("assets").toRealPath(), glob.path().toRealPath());

        assertNull(LinModuleResolver.resolveEmbed(file, "/etc/passwd"));
        assertNull(LinModuleResolver.resolveEmbed(file, "../secret.txt"));
        assertNull(LinModuleResolver.resolveEmbed(file, "assets/../../secret.txt"));
        assertNull(LinModuleResolver.resolveEmbed(file, "C:\\Windows\\System32\\cmd.exe"));
    }

    @Test
    public void resolvesConfigTargetsForLinTomlAndLinLock() throws IOException {
        Path ws = tmp.newFolder("cfg-ws").toPath();
        Path pkg = Files.createDirectories(ws.resolve("app"));
        Path srcDir = Files.createDirectories(pkg.resolve("src"));
        Path mainLin = Files.writeString(srcDir.resolve("main.lin"), "fun Main() {}\n");
        Path protoDir = Files.createDirectories(pkg.resolve("proto"));
        Path genEntry = Files.writeString(pkg.resolve("gen.lin"), "fun Main() {}\n");

        Path dep = Files.createDirectories(ws.resolve("dep"));
        Path depToml = Files.writeString(dep.resolve("lin.toml"), "[package]\nname=\"dep\"\n");

        Path toml = Files.writeString(pkg.resolve("lin.toml"), """
                [package]
                name = "app"
                entry = "src"

                [dependencies]
                dep = { path = "../dep" }

                [[generators]]
                entry = "gen.lin"
                inputs = ["proto/*.proto"]
                """, StandardCharsets.UTF_8);

        var entryTarget = LinModuleResolver.resolveConfigTarget(toml, 2, 10, null, null, null);
        assertNotNull(entryTarget);
        assertEquals(mainLin.normalize(), entryTarget.path().normalize());

        var depTarget = LinModuleResolver.resolveConfigTarget(toml, 5, 15, null, null, null);
        assertNotNull(depTarget);
        assertEquals(depToml.normalize(), depTarget.path().normalize());

        var genTarget = LinModuleResolver.resolveConfigTarget(toml, 8, 10, null, null, null);
        assertNotNull(genTarget);
        assertEquals(genEntry.normalize(), genTarget.path().normalize());

        var inputTarget = LinModuleResolver.resolveConfigTarget(toml, 9, 12, null, null, null);
        assertNotNull(inputTarget);
        assertEquals(protoDir.normalize(), inputTarget.path().normalize());

        Path lock = Files.writeString(pkg.resolve("lin.lock"), """
                [[package]]
                name = "dep"
                source = "path+../dep"
                """, StandardCharsets.UTF_8);
        var lockTarget = LinModuleResolver.resolveConfigTarget(lock, 1, 5, null, null, null);
        assertNotNull(lockTarget);
        assertEquals(depToml.normalize(), lockTarget.path().normalize());
    }

    @Test
    public void collectsExtensionMethodsFromDefBlocks() {
        Set<String> methods = new java.util.HashSet<>();
        LinModuleResolver.collectExtensionMethodsFromText("""
                pub struct Foo {}
                def Foo {
                    pub fun Format(self) -> String { "" }
                    fun Helper(self) {}
                }
                pub fun TopLevel() {}
                """, methods);
        assertTrue(methods.contains("Format"));
        assertTrue(methods.contains("Helper"));
        assertEquals(2, methods.size());
    }

    @Test
    public void resolves0220GlobalPackageCacheAndLegacyLayouts() throws IOException {
        Path ws = tmp.newFolder("cache022-ws").toPath();
        Path pkg = Files.createDirectories(ws.resolve("app"));
        Path linHome = tmp.newFolder("lin-home").toPath();
        Path userHome = tmp.newFolder("user-home").toPath();

        // 1. 0.22.0 $LIN_HOME/cache/pkg/<host>/<owner>/<repo>/<rev>/lin.toml matching locked git + rev
        Path ghOld = Files.createDirectories(linHome.resolve("cache/pkg/github.com/acme/http/0000000000000000000000000000000000000001"));
        Path ghLocked = Files.createDirectories(linHome.resolve("cache/pkg/github.com/acme/http/abcdef1234567890abcdef1234567890abcdef12"));
        Files.writeString(ghOld.resolve("lin.toml"), "[package]\nname=\"http\"\n");
        Path ghLockedToml = Files.writeString(ghLocked.resolve("lin.toml"), "[package]\nname=\"http\"\n");

        // 2. Host scan fallback in $LIN_HOME/cache/pkg/<host>/<owner>/<repo>/<rev>/lin.toml without git URL
        Path glDir = Files.createDirectories(linHome.resolve("cache/pkg/gitlab.example.com/acme/rpc/deadbeef00000000000000000000000000000001"));
        Path glToml = Files.writeString(glDir.resolve("lin.toml"), "[package]\nname=\"rpc\"\n");

        // 3. 3-level under ~/.lin/cache/pkg/<host>/<owner>/<name>/<rev>/lin.toml
        Path homeThree = Files.createDirectories(userHome.resolve(".lin/cache/pkg/github.com/acme/cache3/1111222233334444555566667777888899990000"));
        Path homeThreeToml = Files.writeString(homeThree.resolve("lin.toml"), "[package]\nname=\"cache3\"\n");

        // 4. Legacy 2-level under ~/.lin/cache/pkg/<owner>/<name>/<ver>/lin.toml
        Path homeTwo = Files.createDirectories(userHome.resolve(".lin/cache/pkg/acme/legacy2/0.4.2"));
        Path homeTwoToml = Files.writeString(homeTwo.resolve("lin.toml"), "[package]\nname=\"legacy2\"\n");

        // 5. Toolchain sysroot parent cache: <tcHome>/toolchains/0.22.0/bin/lin -> <tcHome>/cache/pkg/...
        Path tcHome = tmp.newFolder("tc-home").toPath();
        Path tcSysroot = Files.createDirectories(tcHome.resolve("toolchains/0.22.0"));
        Files.createDirectories(tcSysroot.resolve("std"));
        Path tcBinDir = Files.createDirectories(tcSysroot.resolve("bin"));
        Path tcExe = Files.writeString(tcBinDir.resolve("lin"), "");
        Path tcPkg = Files.createDirectories(tcHome.resolve("cache/pkg/github.com/acme/fromtc/cafebabe00000000000000000000000000000001"));
        Path tcPkgToml = Files.writeString(tcPkg.resolve("lin.toml"), "[package]\nname=\"fromtc\"\n");

        // 6. Legacy .lin/deps/<name>/lin.toml (single-segment alias layout)
        Path legacyLocal = Files.createDirectories(pkg.resolve(".lin/deps/flatdep"));
        Path legacyLocalToml = Files.writeString(legacyLocal.resolve("lin.toml"), "[package]\nname=\"flatdep\"\n");

        Path lock = Files.writeString(pkg.resolve("lin.lock"), """
                [[package]]
                name = "http"
                pkg = "acme/http"
                version = "0.5.0"
                git = "https://github.com/acme/http.git"
                rev = "abcdef1234567890abcdef1234567890abcdef12"
                """, StandardCharsets.UTF_8);

        var r1 = LinModuleResolver.resolveDependency(pkg, null, "acme/http", null, linHome.toString(), userHome.toString());
        assertNotNull(r1);
        assertEquals(ghLockedToml.normalize(), r1.path().normalize());

        // Clicking rev/git/pkg in 0.22.0 lin.lock also resolves into global cache
        var rLock = LinModuleResolver.resolveConfigTarget(lock, 5, 10, null, linHome.toString(), userHome.toString());
        assertNotNull(rLock);
        assertEquals(ghLockedToml.normalize(), rLock.path().normalize());

        var r2 = LinModuleResolver.resolveDependency(pkg, null, "acme/rpc", null, linHome.toString(), userHome.toString());
        assertNotNull(r2);
        assertEquals(glToml.normalize(), r2.path().normalize());

        var r3 = LinModuleResolver.resolveDependency(pkg, null, "acme/cache3", null, linHome.toString(), userHome.toString());
        assertNotNull(r3);
        assertEquals(homeThreeToml.normalize(), r3.path().normalize());

        var r4 = LinModuleResolver.resolveDependency(pkg, null, "acme/legacy2", null, linHome.toString(), userHome.toString());
        assertNotNull(r4);
        assertEquals(homeTwoToml.normalize(), r4.path().normalize());

        var r5 = LinModuleResolver.resolveDependency(pkg, null, "acme/fromtc", tcExe.toString(), null, null);
        assertNotNull(r5);
        assertEquals(tcPkgToml.toRealPath(), r5.path().toRealPath());

        var r6 = LinModuleResolver.resolveDependency(pkg, null, "acme/flatdep", null, linHome.toString(), userHome.toString());
        assertNotNull(r6);
        assertEquals(legacyLocalToml.normalize(), r6.path().normalize());
    }

    @Test
    public void resolvesNew0220TomlSections() throws IOException {
        Path ws = tmp.newFolder("sec022-ws").toPath();
        Path pkg = Files.createDirectories(ws.resolve("app"));
        Path linHome = tmp.newFolder("sec-lin-home").toPath();

        Path devDep = Files.createDirectories(ws.resolve("dev-helper"));
        Path devDepToml = Files.writeString(devDep.resolve("lin.toml"), "[package]\nname=\"dev-helper\"\n");

        Path tlsDep = Files.createDirectories(linHome.resolve("cache/pkg/github.com/acme/tls/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"));
        Path tlsDepToml = Files.writeString(tlsDep.resolve("lin.toml"), "[package]\nname=\"tls\"\n");

        Path localReg = Files.createDirectories(ws.resolve("local-registry"));

        Path toml = Files.writeString(pkg.resolve("lin.toml"), """
                [package]
                name = "app"
                entry = "src"

                [dependencies]
                tls = { pkg = "acme/tls", version = ">=0.1.0" }

                [dev-dependencies]
                dev_helper = { path = "../dev-helper" }

                [features]
                default = ["extra", "dep:tls"]
                extra = ["tls/alpn"]

                [audit]
                deny_unsafe_deps = ["tls"]
                allow_extern = ["dev_helper"]
                check_no_alloc = true
                fail_on = "warn"

                [registries]
                corp = "https://git.corp.example/lin-packages.git"
                local = "../local-registry"

                [registries.private]
                index = "git@github.com:acme/private-index.git"
                path = "../local-registry"
                """, StandardCharsets.UTF_8);

        // [dev-dependencies] -> line 8
        var devTarget = LinModuleResolver.resolveConfigTarget(toml, 8, 12, null, linHome.toString(), null);
        assertNotNull(devTarget);
        assertEquals(devDepToml.normalize(), devTarget.path().normalize());

        // [features] -> line 11: "extra" jumps to feature definition line 13 (1-based)
        var featRef = LinModuleResolver.resolveConfigTarget(toml, 11, 13, null, linHome.toString(), null);
        assertNotNull(featRef);
        assertEquals(toml.normalize(), featRef.path().normalize());
        assertEquals(13, featRef.line());

        // [features] -> line 11: "dep:tls" resolves global cache dependency
        var featDep = LinModuleResolver.resolveConfigTarget(toml, 11, 24, null, linHome.toString(), null);
        assertNotNull(featDep);
        assertEquals(tlsDepToml.normalize(), featDep.path().normalize());

        // [features] -> line 12: "tls/alpn" resolves global cache dependency
        var featSlash = LinModuleResolver.resolveConfigTarget(toml, 12, 12, null, linHome.toString(), null);
        assertNotNull(featSlash);
        assertEquals(tlsDepToml.normalize(), featSlash.path().normalize());

        // [audit] -> line 15: deny_unsafe_deps = ["tls"]
        var auditDeny = LinModuleResolver.resolveConfigTarget(toml, 15, 22, null, linHome.toString(), null);
        assertNotNull(auditDeny);
        assertEquals(tlsDepToml.normalize(), auditDeny.path().normalize());

        // [audit] -> line 16: allow_extern = ["dev_helper"]
        var auditAllow = LinModuleResolver.resolveConfigTarget(toml, 16, 20, null, linHome.toString(), null);
        assertNotNull(auditAllow);
        assertEquals(devDepToml.normalize(), auditAllow.path().normalize());

        // [audit] -> lines 17-18: scalar config options cleanly return null
        assertNull(LinModuleResolver.resolveConfigTarget(toml, 17, 10, null, linHome.toString(), null));
        assertNull(LinModuleResolver.resolveConfigTarget(toml, 18, 12, null, linHome.toString(), null));

        // [registries] -> remote URL returns null, local path resolves
        assertNull(LinModuleResolver.resolveConfigTarget(toml, 21, 15, null, linHome.toString(), null));
        var regLocal = LinModuleResolver.resolveConfigTarget(toml, 22, 12, null, linHome.toString(), null);
        assertNotNull(regLocal);
        assertEquals(localReg.normalize(), regLocal.path().normalize());

        // [registries.private] -> remote ssh returns null, local path resolves
        assertNull(LinModuleResolver.resolveConfigTarget(toml, 25, 15, null, linHome.toString(), null));
        var regPrivLocal = LinModuleResolver.resolveConfigTarget(toml, 26, 12, null, linHome.toString(), null);
        assertNotNull(regPrivLocal);
        assertEquals(localReg.normalize(), regPrivLocal.path().normalize());
    }

    @Test
    public void resolvesSiblingLinDeclarationFromSpecFile() throws IOException {
        Path dir = tmp.newFolder("spec-nav").toPath();
        Path specFile = Files.writeString(dir.resolve("pricing.lins"), "spec module .\n");
        Path implFile = Files.writeString(dir.resolve("pricing.lin"), """
                pub enum PricingError {
                    Invalid
                }
                pub struct Order {
                    pub total: I64
                }
                pub trait Discount {
                    fun Rate(self) -> I64
                }
                def Order {
                    pub fun Total(self) -> I64 { self.total }
                }
                pub fun CalcPayable(o: Order) -> I64 { o.Total() }
                """, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("pricing_test.lin"), "fun TestOnly() {}\n", StandardCharsets.UTF_8);

        var enumTarget = LinModuleResolver.findSiblingLinDeclaration(specFile, "PricingError", null);
        assertNotNull(enumTarget);
        assertEquals(implFile.normalize(), enumTarget.path().normalize());
        assertEquals(1, enumTarget.line());

        var structTarget = LinModuleResolver.findSiblingLinDeclaration(specFile, "Order", null);
        assertNotNull(structTarget);
        assertEquals(4, structTarget.line());

        var traitTarget = LinModuleResolver.findSiblingLinDeclaration(specFile, "Discount", null);
        assertNotNull(traitTarget);
        assertEquals(7, traitTarget.line());

        var methodTarget = LinModuleResolver.findSiblingLinDeclaration(specFile, "Total", "Order");
        assertNotNull(methodTarget);
        assertEquals(11, methodTarget.line());

        var funTarget = LinModuleResolver.findSiblingLinDeclaration(specFile, "CalcPayable", null);
        assertNotNull(funTarget);
        assertEquals(13, funTarget.line());

        // *_test.lin is skipped
        assertNull(LinModuleResolver.findSiblingLinDeclaration(specFile, "TestOnly", null));
    }
}
