# Lin JetBrains IDE 插件

面向 JetBrains 系列 IDE（**2024.3、2025.3、2026.3+**，包括 IntelliJ IDEA、GoLand、CLion、RustRover、PyCharm、WebStorm 等）的社区版 [Lin](https://linlang-dev.github.io/lin/) 语言插件。

本插件采用**原生混合架构 + 纯 Java 21**（零 Kotlin 运行时依赖、零 `org.jetbrains.plugins.textmate` / `org.toml.lang` 依赖），并声明 `require-restart="true"` 与 [LSP4IJ](https://plugins.jetbrains.com/plugin/23257-lsp4ij) 生命周期对齐：

- **原生 Lin 0.21.x / 0.22.0 语言支持**：手写状态机词法器、轻量容错 PSI、语法高亮、可自定义 Color Settings Page、括号匹配、注释、引号配对与代码折叠（`import` 分组、`{...}` 块、`/*...*/` 块注释、连续 `///` / `//!` 文档注释块及多行 `"""..."""` 字符串）
- **完整的 `.lins`（Lin Spec）契约支持**：独立 `LinSpec` 语言与文件类型、22 个契约关键字与 8 个策略能力高亮、括号/引号/注释/折叠、LSP4IJ `languageId="lins"` 映射、LSP 离线 `.lins` → 同目录 `.lin` 跳转兜底，以及 `spec module` / `fun` 左侧 `lin spec verify` 运行按钮
- **全量语法糖覆盖**：嵌套块注释、`///` / `//!` 文档注释、扩展原始/多行字符串（`#"..."#`、`#"""..."""#`）及嵌套内插、字节串、`i128`/`u128`/`f16` 后缀、42 个运算符、`@file:Attr`、循环标签、反引号转义标识符（`` `type` ``、`` `match` ``）、箭头与泛型 Trailing Lambda、Unicode 标识符及 Phase 2 内联 `asm`
- **内置 `lin lsp`（via LSP4IJ）**：同时覆盖 `.lin` 与 `.lins` 的诊断、悬停文档、跳转定义、查找用法、重命名、补全、结构视图与格式化
- **全链路跳转与零依赖配置导航**：支持 `import` 路径与选择性导入符号、`@Embed("...")`（拦截绝对路径与 `..` 越界）、`prelude` 内建符号、LSP 离线本地/同模块兜底、0.22.0 全局只读包缓存（`$LIN_HOME/cache/pkg/<host>/<owner>/<repo>/<rev>/lin.toml`），以及 `lin.toml` / `lin.lock`（含 `[dev-dependencies]`、`[features]`、`[audit]`、`[registries]`）跳转（不依赖 `org.toml.lang`，GoLand 开箱即用）
- **语义增强与 Quick-Fix**：上下文关键字、注解、`.Variant`、声明、调用/字段区分、循环标签、可变 `var` 下划线区分 `let`（支持作用域遮蔽）、单参箭头 Lambda（`req => req.path`）与泛型 Trailing Lambda（`pool.With[T] { st => ... }`）参数绑定、未使用 `import` / 选择性导入项灰显与一键移除（保守放行扩展方法导入）、同目录跨文件保守校验的未使用私有顶层函数/常量，以及 LSP 未启动时的未使用局部变量兜底
- **Gutter 运行与模板**：`fun Main()`、`@Test`、`@Bench` 与 `.lins` `spec module` / `fun` 左侧运行按钮及可点击 `file.lin:line:col` 报错控制台，内置 14 个 Live Templates
- **实时探测与自动重启 LSP**：**Settings | Tools | Lin** 实时显示探测路径、来源与 `lin --version`，保存后自动重启所有已打开项目的 `linLsp`

## 兼容版本矩阵

| IDE 版本 | Build | LSP4IJ |
| :--- | :---: | :---: |
| **2024.3** | `243.*` | `0.30.3`（242+） |
| **2025.3** | `253.*` | `0.31.x`（253+） |
| **2026.3+** | `263+` | `0.31.x`（253+） |

## 本地安装方式

1. 若之前安装过旧版 `io.github.linlang.lin`，请**先卸载旧插件**并重启 IDE。
2. 打开 **Settings | Plugins | 右上角齿轮 | Install Plugin from Disk...**，选择 `build/distributions/intellij-lin-0.3.0.zip`。
3. 如未安装 `LSP4IJ`，按提示自动安装。
4. 按提示**重启 IDE**（本插件与 LSP4IJ 均要求重启后生效，避免动态加载触发类加载器冲突）。

## `lin` 可执行文件查找顺序

1. **Settings | Tools | Lin** 中手动配置的路径
2. 项目根目录 `.lin/bin/lin(.exe)`
3. 项目根目录 `lin/.lin/bin/lin(.exe)`（适配 `lin-community` 聚合工作区）
4. 向上最多 3 层父目录的 `lin/.lin/bin/lin(.exe)`（适配单独打开某个社区包仓库）
5. `$LIN_HOME/bin/lin(.exe)`、`$LIN_HOME/.lin/bin/lin(.exe)` 或 `$LIN_HOME/toolchains/<ver>/bin/lin(.exe)`（优先 `default_toolchain`，否则取最高 SemVer）
6. `~/.lin/bin/lin(.exe)` 或 `~/.lin/toolchains/<ver>/bin/lin(.exe)`
7. `PATH`（命中后解析符号链接真实路径，确保 `lin lsp` 能找到 `std/` 和 `core/`）
8. 兜底返回 `lin` / `lin.exe`

修改并保存路径后，插件会自动重启所有已打开项目中的 **Lin Language Server**。

## 开发与校验

```bash
./gradlew clean test buildPlugin
# 产物：build/distributions/intellij-lin-0.3.0.zip

# 校验 2024.3 基线、2025.3 与本机 2026.3 IDE：
./gradlew verifyPlugin -PverifyMatrix=true -PverifyLocalIdes="/Applications/IntelliJ IDEA.app,/Applications/GoLand.app"
```

## 许可证

Apache-2.0，详见 [LICENSE](LICENSE)。
