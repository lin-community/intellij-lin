import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("java")
    id("org.jetbrains.intellij.platform")
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    intellijPlatform {
        create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("platformVersion"))
        plugin("com.redhat.devtools.lsp4ij", providers.gradleProperty("lsp4ijVersion").get())
        pluginVerifier()
        zipSigner()
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
}

intellijPlatform {
    buildSearchableOptions = false

    pluginConfiguration {
        id = "dev.linlang.lin"
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")
        description = """
            <p>Official community <a href="https://linlang-dev.github.io/lin/">Lin</a> language plugin for JetBrains IDEs (2024.3, 2025.3, 2026.3+).</p>
            <ul>
              <li>Native Lin 0.21.x / 0.22.0 lexer, lightweight PSI, syntax highlighting, color settings page, brace matching, commenting, quote handling, and code folding (zero TextMate dependency)</li>
              <li>First-class <code>.lins</code> (Lin Spec) support: native lexer, syntax highlighting, brace/quote/comment/folding support, LSP4IJ <code>lins</code> mapping, offline <code>.lins</code> → sibling <code>.lin</code> go-to-declaration, and gutter <code>lin spec verify</code> runner</li>
              <li>Full syntax sugar support: nested block comments, doc comments (<code>///</code>, <code>//!</code>), extended raw/multiline strings (<code>#"..."#</code>, <code>#&quot;&quot;&quot;...&quot;&quot;&quot;#</code>) with nested interpolations, byte strings, <code>i128/u128/f16</code> suffixes, all 42 operators, <code>@file:Attr</code>, loop labels, backtick-escaped identifiers (<code>`type`</code>), arrow &amp; generic trailing lambdas, Unicode identifiers, and Phase 2 inline <code>asm</code></li>
              <li>Language server powered by built-in <code>lin lsp</code> via LSP4IJ: diagnostics, hover, go to definition, find usages, rename, completion, document symbols, and formatting for both <code>.lin</code> and <code>.lins</code></li>
              <li>Navigation for <code>import</code> paths, selective imports, <code>@Embed</code> assets, <code>prelude</code> built-ins, 0.22.0 global read-only package cache (<code>${'$'}LIN_HOME/cache/pkg/&lt;host&gt;/&lt;owner&gt;/&lt;repo&gt;/&lt;rev&gt;</code>), and <code>lin.toml</code> / <code>lin.lock</code> sections including <code>[dev-dependencies]</code>, <code>[features]</code>, <code>[audit]</code>, and <code>[registries]</code> (zero TOML plugin dependency)</li>
              <li>Used/unused and mutability visuals: underlined mutable <code>var</code> vs <code>let</code>, unused <code>import</code> / selective symbol dimming with quick-fix (extension-method aware), conservative cross-file unused private top-level detection, and offline unused local fallback</li>
              <li>Gutter run buttons for <code>fun Main()</code>, <code>@Test</code>, <code>@Bench</code>, and <code>.lins</code> <code>spec module</code> / <code>fun</code> contracts with clickable <code>file.lin:line:col</code> console links, plus 14 live templates</li>
              <li>Automatic <code>lin</code> executable discovery and automatic LSP restart when changing the path under Settings | Tools | Lin</li>
            </ul>
        """.trimIndent()
        changeNotes = """
            <h3>0.3.0</h3>
            <ul>
              <li>Added full <code>.lins</code> (Lin Spec) support: <code>LinSpecLanguage</code>, <code>LinSpecFileType</code>, <code>LinSpecLexer</code> (22 contract keywords &amp; 8 policy capabilities), syntax highlighting, lightweight PSI, brace matching, commenting, quote handling, code folding, and LSP4IJ <code>languageId="lins"</code> mapping.</li>
              <li>Added offline go-to-declaration fallback from <code>*.lins</code> <code>fun</code>/<code>struct</code>/<code>enum</code>/<code>trait</code> names (including <code>fun Type.Method</code>) to matching declarations in sibling <code>*.lin</code> files when LSP is inactive.</li>
              <li>Added gutter Run icons in <code>.lins</code> files (<code>spec module</code> and <code>fun</code> declarations) running <code>lin spec verify</code> via <code>LinCommandRunner</code>.</li>
              <li>Added Lin 0.22.0 backtick-escaped identifier lexing (e.g. <code>`type`</code>, <code>`match`</code>) in <code>LinLexer</code>.</li>
              <li>Upgraded <code>LinModuleResolver</code> for the 0.22.0 global read-only package cache (<code>${'$'}LIN_HOME/cache/pkg/&lt;host&gt;/&lt;owner&gt;/&lt;repo&gt;/&lt;rev&gt;/lin.toml</code>, sysroot &amp; <code>~/.lin/cache/pkg</code> 3-level and legacy 2-level layouts, plus legacy <code>.lin/deps/</code>) and <code>lin.toml</code> navigation in <code>[dev-dependencies]</code>, <code>[features]</code>, <code>[audit]</code>, and <code>[registries]</code>.</li>
              <li>Enhanced <code>LinAnalysis</code> to register parameter bindings for single-param unparenthesized arrow lambdas (<code>req =&gt; req.path</code>), parenthesized arrow lambdas, and generic trailing lambdas (<code>pool.With[T] { st =&gt; ... }</code>) so parameters are highlighted and never falsely flagged unused.</li>
            </ul>
            <h3>0.2.0</h3>
            <ul>
              <li>Rebuilt as a native hybrid pure Java 21 plugin (zero Kotlin runtime dependency, zero TextMate/TOML plugin dependency).</li>
              <li>Added <code>require-restart="true"</code> to align with LSP4IJ lifecycle and eliminate dynamic classloader crashes on install or update.</li>
              <li>Expanded compatibility baseline to JetBrains IDEs 2024.3 (243), 2025.3 (253), and 2026.3+ (263+).</li>
              <li>Implemented native Lin 0.21.0 lexer, lightweight PSI, Color Settings Page, brace matching, commenting, quote handler, and code folding.</li>
              <li>Added navigation for <code>import</code>, <code>@Embed</code>, <code>prelude</code> built-ins, and <code>lin.toml</code> / <code>lin.lock</code>.</li>
              <li>Added semantic annotator for <code>var</code> mutability, unused <code>import</code>s (with quick-fix), and conservative cross-file unused private top-level symbols.</li>
              <li>Added gutter run/test/bench icons with clickable error console links, 14 live templates, live <code>lin</code> detection &amp; version display, and automatic LSP restart on settings apply.</li>
              <li>Migrated plugin ID to <code>dev.linlang.lin</code>.</li>
            </ul>
        """.trimIndent()
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
        vendor {
            name = "Lin Community"
            url = "https://github.com/lin-community/intellij-lin"
        }
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        channels = listOf("default")
    }

    signing {
        certificateChain = providers.environmentVariable("JETBRAINS_CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("JETBRAINS_PRIVATE_KEY")
        password = providers.environmentVariable("JETBRAINS_PRIVATE_KEY_PASSWORD")
    }

    pluginVerification {
        ides {
            current()
            if (providers.gradleProperty("verifyMatrix").orNull == "true") {
                create(IntelliJPlatformType.IntellijIdea, "2025.3.6.4")
            }
            providers.gradleProperty("verifyLocalIdes").orNull
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.forEach { path ->
                    val dir = file(path)
                    if (dir.exists()) {
                        local(dir)
                    }
                }
        }
    }
}
