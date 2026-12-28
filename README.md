# Lin for JetBrains IDEs

Community [Lin](https://linlang-dev.github.io/lin/) language support plugin for JetBrains IDEs (**2024.3, 2025.3, and 2026.3+**: IntelliJ IDEA, GoLand, CLion, RustRover, PyCharm, WebStorm, and other IntelliJ-based IDEs).

Built as a **native hybrid pure Java 21** plugin (zero Kotlin runtime dependency, zero TextMate/TOML plugin dependency) with `require-restart="true"` to align cleanly with [LSP4IJ](https://plugins.jetbrains.com/plugin/23257-lsp4ij):

- **Native Lin 0.21.x / 0.22.0 language support**: hand-written stateful lexer, lightweight fault-tolerant PSI, syntax highlighting, customizable Color Settings Page, brace matching, commenting, quote handling, and code folding (`import` groups, `{...}` blocks, `/*...*/` comments, `///` / `//!` doc comment blocks, and multiline `"""..."""` strings)
- **First-class `.lins` (Lin Spec) support**: dedicated `LinSpec` language & file type, contract keyword & capability highlighting, brace/quote/comment/folding support, LSP4IJ `languageId="lins"` mapping, offline `.lins` → sibling `.lin` go-to-declaration fallback, and gutter Run icons invoking `lin spec verify`
- **Full syntax sugar coverage**: nested block comments, `///` / `//!` doc comments, extended raw/multiline strings (`#"..."#`, `#"""..."""#`) with nested interpolations, byte strings, `i128`/`u128`/`f16` suffixes, all 42 operators, `@file:Attr`, loop labels, backtick-escaped identifiers (`` `type` ``, `` `match` ``), arrow & generic trailing lambdas, Unicode identifiers, and Phase 2 inline `asm`
- **Built-in `lin lsp` via LSP4IJ**: diagnostics, hover, go to definition, find usages, rename, completion, document symbols, and formatting for both `.lin` and `.lins`
- **Cross-file & config navigation**: `import` paths, selective import symbols, `@Embed("...")` assets (traversal-safe), `prelude` built-ins, offline local/same-module fallback, 0.22.0 global read-only package cache (`$LIN_HOME/cache/pkg/<host>/<owner>/<repo>/<rev>/lin.toml`), and `lin.toml` / `lin.lock` navigation including `[dev-dependencies]`, `[features]`, `[audit]`, and `[registries]` (zero `org.toml.lang` dependency)
- **Semantic annotator & quick-fix**: contextual keywords, attributes, `.Variant`, declarations, calls vs fields, loop labels, underlined mutable `var` vs `let` with shadowing, arrow & generic trailing lambda parameter bindings (`req => req.path`, `pool.With[T] { st => ... }`), unused `import` / selective symbol dimming with quick-fix (extension-method aware), conservative cross-file unused private top-level detection, and offline unused local fallback (yields to `lin lsp` when running)
- **Run/Test/Bench/Spec gutter & templates**: gutter icons for `fun Main()`, `@Test`, `@Bench`, and `.lins` `spec module` / `fun` contracts with clickable `file.lin:line:col` console links, plus 14 live templates
- **Automatic `lin` discovery & LSP restart**: detects `lin` path + version in **Settings | Tools | Lin** and automatically restarts `linLsp` across open projects on apply

## Supported IDEs

| IDE Line | Build Range | LSP4IJ |
| :--- | :---: | :---: |
| **2024.3** | `243.*` | `0.30.3` (242+) |
| **2025.3** | `253.*` | `0.31.x` (253+) |
| **2026.3+** | `263+` | `0.31.x` (253+) |

## Installation (From Disk)

1. If you previously installed the old `io.github.linlang.lin` plugin, **uninstall it first** and restart the IDE.
2. Open **Settings | Plugins | Gear icon | Install Plugin from Disk...** and select `intellij-lin-0.3.0.zip`.
3. Install `LSP4IJ` when prompted (if not already installed).
4. **Restart the IDE** when prompted (required because both this plugin and LSP4IJ declare `require-restart="true"`).

## `lin` Executable Discovery Order

1. Custom path configured under **Settings | Tools | Lin**
2. Workspace root `.lin/bin/lin(.exe)`
3. Workspace `lin/.lin/bin/lin(.exe)` (e.g. the `lin-community` monorepo)
4. Up to 3 ancestor directories containing `lin/.lin/bin/lin(.exe)` (e.g. opening a single package repository next to `lin/`)
5. `$LIN_HOME/bin/lin(.exe)`, `$LIN_HOME/.lin/bin/lin(.exe)`, or `$LIN_HOME/toolchains/<ver>/bin/lin(.exe)` (`default_toolchain` first, otherwise highest SemVer)
6. `~/.lin/bin/lin(.exe)` or `~/.lin/toolchains/<ver>/bin/lin(.exe)`
7. `PATH` lookup (canonicalized to the real path so `lin lsp` locates `std/` and `core/`)
8. Bare `lin` / `lin.exe` fallback

Saving a new path under **Settings | Tools | Lin** automatically restarts **Lin Language Server** across all open projects.

## Development & Verification

Requires JDK 21:

```bash
./gradlew clean test buildPlugin
# Output: build/distributions/intellij-lin-0.3.0.zip

# Verify against 2024.3 baseline, 2025.3, and local 2026.3 IDEs:
./gradlew verifyPlugin -PverifyMatrix=true -PverifyLocalIdes="/Applications/IntelliJ IDEA.app,/Applications/GoLand.app"
```

## License

Apache-2.0 — see [LICENSE](LICENSE).
