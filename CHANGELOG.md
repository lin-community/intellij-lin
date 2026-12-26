# Changelog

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
