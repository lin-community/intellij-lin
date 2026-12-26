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
}
