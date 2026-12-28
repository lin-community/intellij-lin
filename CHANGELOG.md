# Changelog

## 0.3.0

- Added full **`.lins` (Lin Spec)** support under `dev.linlang.lin.spec`: `LinSpecLanguage`, `LinSpecFileType`, `LinSpecTokenTypes` (22 contract keywords & 8 policy capabilities aligned with `linlang-dev/lin` `lins.tmLanguage.json`), `LinSpecLexer`, `LinSpecSyntaxHighlighter`, `LinSpecFile`, `LinSpecParserDefinition`, brace matching, commenting, quote handling, code folding, and LSP4IJ `languageId="lins"` mapping.
- Added offline go-to-declaration fallback in `LinGotoDeclarationHandler`: clicking a `fun`/`struct`/`enum`/`trait` name (including `fun Type.Method`) in `*.lins` jumps to the matching declaration in sibling `*.lin` files when `linLsp` is inactive.
- Added gutter Run icons in `.lins` files (`spec module` and `fun` contracts) executing `lin spec verify` via `LinCommandRunner`.
- Added Lin 0.22.0 **backtick-escaped identifier** support (e.g. `` `type` ``, `` `match` ``) in `LinLexer`.
- Upgraded `LinModuleResolver` for the **0.22.0 global read-only package cache** (`$LIN_HOME/cache/pkg/<host>/<owner>/<repo>/<rev>/lin.toml`, checking `LIN_HOME`, `resolveSysroot(...)`, and `~/.lin/cache/pkg/` across 3-level `<host>/<owner>/<name>/<rev>` and legacy 2-level `<owner>/<name>/<ver>` layouts, plus legacy `.lin/deps/`) and added `lin.toml` navigation support for `[dev-dependencies]`, `[features]`, `[audit]`, and `[registries]`.
- Enhanced `LinAnalysis` to register parameter bindings for single-param unparenthesized arrow lambdas (`req => req.path`), parenthesized arrow lambdas, and generic trailing lambdas (`pool.With[T] { st => ... }`) so lambda parameters are properly highlighted, shadow outer bindings, and are never falsely flagged unused.

## 0.2.0

- Rebuilt as a native hybrid **pure Java 21** plugin (zero Kotlin runtime dependency, zero `org.jetbrains.plugins.textmate` dependency, zero `org.toml.lang` dependency).
- Added `require-restart="true"` in `plugin.xml` to align with LSP4IJ lifecycle and eliminate dynamic classloader crashes on install/update.
- Expanded compatibility baseline to JetBrains IDEs **2024.3 (`243`), 2025.3 (`253`), and 2026.3+ (`263+`)**, compiling against `2024.3.7` and `LSP4IJ 0.30.3`.
- Migrated plugin ID from `io.github.linlang.lin` to `dev.linlang.lin`.
- Implemented native Lin 0.21.0 `LinLexer`, lightweight `LinParserDefinition`, `LinSyntaxHighlighter`, `LinColorSettingsPage`, `LinBraceMatcher`, `LinCommenter`, `LinQuoteHandler`, and `LinFoldingBuilder` (folding `import` groups, `{...}` blocks, multiline `/*...*/` comments, consecutive `///`/`//!` doc comment blocks `>= 3` lines, and multiline `"""..."""` strings).
- Added `LinModuleResolver`, `LinGotoDeclarationHandler` (`import` paths & selective symbols, `@Embed` with absolute/traversal rejection, `prelude` built-ins, and offline local/same-module fallback), and `LinConfigGotoDeclarationHandler` (`lin.toml` & `lin.lock` without TOML plugin dependency).
- Added `LinAnalysis`, `LinSemanticAnnotator` (cached via `CachedValuesManager`), and `RemoveUnusedImportQuickFix`: contextual keywords, attributes, `.Variant`, declarations, calls vs fields, loop labels, `var` vs `let` with shadowing, unused `import` & selective item dimming (conservatively preserving extension-method imports), conservative cross-file unused private top-level functions/consts (up to 128 siblings), and offline unused local fallback when `linLsp` is not started.
- Added `LinRunLineMarkerContributor` (`fun Main`, `@Test`, `@Bench`), `LinCommandRunner` (clickable `file.lin:line:col` console links via `RegexpFilter`), and `LinTemplateContextType` with 14 live templates.
- Enhanced `LinConfigurable` to display detected `lin` path, source, and `lin --version` (2s bounded timeout), and automatically restart `linLsp` across open projects on `apply()`.
- Hardened `lin` executable discovery: prioritizes `lin/` subdirectory (ignores unrelated subdirs), rejects path traversal in `default_toolchain`, canonicalizes `PATH` symlinks, and uses `CONSOLE` parent environment type for GUI-launched IDEs.
