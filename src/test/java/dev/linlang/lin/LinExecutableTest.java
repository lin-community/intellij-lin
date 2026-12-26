package dev.linlang.lin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;

public final class LinExecutableTest {

    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    private final String binName = LinExecutable.binName();

    private Path fakeLin(Path dir) throws IOException {
        Path bin = dir.resolve(".lin").resolve("bin");
        Files.createDirectories(bin);
        return Files.createFile(bin.resolve(binName)).toRealPath();
    }

    private Path fakeDirectBin(Path root) throws IOException {
        Path bin = root.resolve("bin");
        Files.createDirectories(bin);
        return Files.createFile(bin.resolve(binName)).toRealPath();
    }

    private Path fakeToolchainBin(Path linHome, String version) throws IOException {
        Path bin = linHome.resolve("toolchains").resolve(version).resolve("bin");
        Files.createDirectories(bin);
        return Files.createFile(bin.resolve(binName)).toRealPath();
    }

    @Test
    public void configuredPathWins() throws IOException {
        Path ws = tmp.newFolder("ws").toPath();
        fakeLin(ws);
        Path custom = fakeLin(tmp.newFolder("custom").toPath());
        assertEquals(custom.toString(), LinExecutable.resolve("  " + custom + "  ", ws.toString(), null, null, null));
    }

    @Test
    public void workspaceRoot() throws IOException {
        Path ws = tmp.newFolder("ws-root").toPath();
        Path lin = fakeLin(ws);
        assertEquals(lin.toString(), LinExecutable.resolve("", ws.toString(), null, null, null));
    }

    @Test
    public void aggregateWorkspacePrioritizesLinSubdir() throws IOException {
        Path ws = tmp.newFolder("lin-community").toPath();
        fakeLin(ws.resolve("aaa-unrelated"));
        Path lin = fakeLin(ws.resolve("lin"));
        assertEquals(lin.toString(), LinExecutable.resolve("", ws.toString(), null, null, null));
    }

    @Test
    public void unrelatedWorkspaceSubdirIsIgnored() throws IOException {
        Path ws = tmp.newFolder("ws-unrelated").toPath();
        fakeLin(ws.resolve("other-tool"));
        assertEquals(binName, LinExecutable.resolve("", ws.toString(), null, null, null));
    }

    @Test
    public void libraryOpenedAloneFindsSiblingCompiler() throws IOException {
        Path ws = tmp.newFolder("lin-community-parent").toPath();
        Path lib = Files.createDirectories(ws.resolve("uuid"));
        Path lin = fakeLin(ws.resolve("lin"));
        assertEquals(lin.toString(), LinExecutable.resolve("", lib.toString(), null, null, null));
    }

    @Test
    public void userHomeInstall() throws IOException {
        Path ws = tmp.newFolder("project-home").toPath();
        Path home = tmp.newFolder("home").toPath();
        Path lin = fakeLin(home);
        assertEquals(lin.toString(), LinExecutable.resolve("", ws.toString(), home.toString(), null, null));
    }

    @Test
    public void symlinkInConfiguredPathIsCanonicalized() throws IOException {
        Path real = fakeLin(tmp.newFolder("real").toPath());
        Path link = tmp.getRoot().toPath().resolve("lin-link");
        Files.createSymbolicLink(link, real);
        assertEquals(real.toString(), LinExecutable.resolve(link.toString(), null, null, null, null));
    }

    @Test
    public void symlinkOnPathIsFoundAndCanonicalized() throws IOException {
        Path real = fakeLin(tmp.newFolder("real-path").toPath());
        Path pathBin = tmp.newFolder("usr-local-bin").toPath();
        Path link = pathBin.resolve(binName);
        Files.createSymbolicLink(link, real);
        Path emptyWs = tmp.newFolder("empty-ws-path").toPath();
        assertEquals(real.toString(), LinExecutable.resolve("", emptyWs.toString(), null, null, pathBin.toString()));
    }

    @Test
    public void linHomeDirectBin() throws IOException {
        Path ws = tmp.newFolder("project-lh-bin").toPath();
        Path linHome = tmp.newFolder("lin-home-bin").toPath();
        Path home = tmp.newFolder("home-lh-bin").toPath();
        Path expected = fakeDirectBin(linHome);
        fakeLin(home);
        assertEquals(expected.toString(), LinExecutable.resolve("", ws.toString(), home.toString(), linHome.toString(), null));
    }

    @Test
    public void linHomeDevCheckout() throws IOException {
        Path ws = tmp.newFolder("project-lh-dev").toPath();
        Path linHome = tmp.newFolder("lin-home-dev").toPath();
        Path expected = fakeLin(linHome);
        assertEquals(expected.toString(), LinExecutable.resolve("", ws.toString(), null, linHome.toString(), null));
    }

    @Test
    public void linHomeDefaultToolchainFallback() throws IOException {
        Path ws = tmp.newFolder("project-lh-def").toPath();
        Path linHome = tmp.newFolder("lin-home-def").toPath();
        Path tc17 = fakeToolchainBin(linHome, "0.17.0");
        fakeToolchainBin(linHome, "0.18.0");
        Files.writeString(linHome.resolve("default_toolchain"), "0.17.0\n", StandardCharsets.UTF_8);
        assertEquals(tc17.toString(), LinExecutable.resolve("", ws.toString(), null, linHome.toString(), null));
    }

    @Test
    public void linHomeRejectsTraversalInDefaultToolchain() throws IOException {
        Path ws = tmp.newFolder("project-lh-trav").toPath();
        Path linHome = tmp.newFolder("lin-home-trav").toPath();
        Path tc21 = fakeToolchainBin(linHome, "0.21.0");
        fakeDirectBin(tmp.newFolder("escape").toPath());
        Files.writeString(linHome.resolve("default_toolchain"), "../escape\n", StandardCharsets.UTF_8);
        assertEquals(tc21.toString(), LinExecutable.resolve("", ws.toString(), null, linHome.toString(), null));
    }

    @Test
    public void linHomeHighestSemverToolchainFallback() throws IOException {
        Path ws = tmp.newFolder("project-lh-semver").toPath();
        Path linHome = tmp.newFolder("lin-home-semver").toPath();
        fakeToolchainBin(linHome, "0.9.0");
        fakeToolchainBin(linHome, "0.21.0-rc.1");
        Path tc21 = fakeToolchainBin(linHome, "0.21.0");
        assertEquals(tc21.toString(), LinExecutable.resolve("", ws.toString(), null, linHome.toString(), null));
    }

    @Test
    public void userHomeToolchainFallback() throws IOException {
        Path ws = tmp.newFolder("project-home-tc").toPath();
        Path home = tmp.newFolder("home-tc").toPath();
        Path linHome = home.resolve(".lin");
        fakeToolchainBin(linHome, "0.20.0");
        Path tc21 = fakeToolchainBin(linHome, "0.21.0");
        assertEquals(tc21.toString(), LinExecutable.resolve("", ws.toString(), home.toString(), null, null));
    }

    @Test
    public void workspaceWinsOverLinHome() throws IOException {
        Path ws = tmp.newFolder("ws-wins").toPath();
        Path linHome = tmp.newFolder("lin-home-loses").toPath();
        Path expected = fakeLin(ws);
        fakeDirectBin(linHome);
        assertEquals(expected.toString(), LinExecutable.resolve("", ws.toString(), null, linHome.toString(), null));
    }

    @Test
    public void fallsBackToBareCommand() throws IOException {
        Path ws = tmp.newFolder("empty").toPath();
        Path noHome = tmp.newFolder("nohome").toPath();
        Path noLinHome = tmp.newFolder("nolinhome").toPath();
        Path emptyPath = tmp.newFolder("emptypath").toPath();
        assertEquals(binName, LinExecutable.resolve("", ws.toString(), noHome.toString(), noLinHome.toString(), emptyPath.toString()));
    }
}
