# `intellij-lin` 原生混合架构设计规范（SPEC）

> **状态**：待评审（Draft for Review）
> **基线版本**：Lin `0.21.0`（参考 `lin/docs/spec.md`、`lin/compiler/tools/lsp.lin`）
> **目标插件版本**：`0.2.0`（插件 ID：`dev.linlang.lin`）
> **兼容性目标**：JetBrains IDE **2024.3 (`243`) / 2025.3 (`253`) / 2026.3+ (`263+`)**（IntelliJ IDEA、GoLand、CLion、RustRover、PyCharm、WebStorm 等）

---

## 1. 背景、目标与兼容性契约

### 1.1 为什么从「TextMate + LSP4IJ 薄壳」升级为「原生混合架构」

当前骨架版本仅依靠 `org.jetbrains.plugins.textmate` + `LSP4IJ` 实现基础高亮与 LSP 转发，在真实开发中存在明显短板：

1. **高亮与语法糖表达受限**：纯 TextMate 无法提供原生 **Color Settings Page**，也无法做到精确的语义着色（如可变 `var` vs 不可变 `let`、函数参数、结构体字段、隐式枚举变体 `.Variant`、`@file:Attr`、扩展原始字符串 `##"..."##` 嵌套内插等）。
2. **缺少已使用/未使用区分与快速修复**：`lin lsp` 当前仅上报局部变量的 `WARN002`，不检测未使用 `import`（模块别名/选择性导入项）及未使用私有顶层声明；且纯 TextMate 无法挂载 Native Annotator 与 Quick-Fix。
3. **缺少跨配置与标准库直跳**：`lin lsp` 对 `lin-prelude://` 返回 `null`（点击 `String`/`List`/`Map`/`Option`/`Result`/`Println` 无法跳转），也不支持点击 `import std.os`、`@Embed("assets/...")`、`lin.toml` 与 `lin.lock` 中的路径/依赖直跳。
4. **IDE 依赖脆弱性与缓存竞争**：
   - TextMate bundle 解压到 IDE `system` 目录存在多实例竞争和旧语法缓存残留风险（曾观测到旧版 `7,936 B` `lin.tmLanguage.json` 残留在缓存中）。
   - **GoLand 2026.3 默认不内置 `org.toml.lang` 插件**，若强依赖 TOML 插件将导致插件在 GoLand 无法加载。
5. **编辑与工程效率缺失**：缺乏原生代码折叠、Live Templates、Gutter 运行按钮（`fun Main()`、`@Test`、`@Bench`）。

因此，本规范确立 **原生混合架构（Native `LinLanguage` + 纯 Java 21 + LSP4IJ）**：

- **移除 `org.jetbrains.plugins.textmate` 硬依赖**：全部 `.lin` 词法、语法、高亮、配色、折叠、注释、括号、引号均由原生 IntelliJ API 驱动，零缓存解压、零旧语法残留。
- **移除 `org.toml.lang` 硬依赖**：对 `lin.toml` / `lin.lock` 使用通用 `GotoDeclarationHandler`（基于文件精确匹配 + 轻量文本行解析），在 IntelliJ IDEA、GoLand、CLion、RustRover 等全系 JetBrains IDE 均开箱即用。

### 1.2 兼容性与防崩溃硬红线

| 约束项 | 规范要求 | 原因 / 依据 |
| :--- | :--- | :--- |
| **插件 ID** | `dev.linlang.lin` | 对齐官方组织 `linlang-dev`；Marketplace 上架后不可更改 |
| **实现语言** | **纯 Java 21**（禁止引入 `org.jetbrains.kotlin.jvm` 插件） | 彻底消除 `.kotlin_module` 元数据版本倒挂（曾导致 Kotlin `2.5.0` vs IDEA `2026.3` 内置 `2.4.0` / `2025.3` `2.2.x` / `2024.3` `2.0.21` 风险），单份 classfile 65 通吃 JBR 21 与 JBR 25 |
| **编译基线** | `IntellijIdeaCommunity 2024.3.7` + `LSP4IJ 0.30.3` | 实测 `ideaIC 2024.3.7` Maven 仓库 HTTP 200（`2024.3.7.1` 无快照 pom 导致解析失败）；`LSP4IJ 0.30.3` 兼容 `242+`，`2025.3`/`2026.3+` 运行时自动搭配 `LSP4IJ 0.31.x`（`253+`） |
| **平台范围** | `sinceBuild = "243"`，不设 `untilBuild` | 覆盖 `2024.3`、`2025.3`、`2026.3+` |
| **重启策略** | `<idea-plugin require-restart="true">` | 与 `LSP4IJ 0.31.1` 的 `require-restart="true"` 严格对齐，杜绝热加载/卸载导致的 `FileViewProviderFactory` 跨 ClassLoader `ClassCastException` 与 IDE 崩溃 |
| **API 洁净度** | 零 `@ApiStatus.Internal`、零实验性私有 API | 确保四端 Plugin Verifier 报告 `0 compatibility problems`、`0 internal API usages` |

---

## 2. 混合架构与职责边界

### 2.1 分层架构图

```mermaid
flowchart TB
    subgraph IDE["JetBrains IDE (2024.3 / 2025.3 / 2026.3+)"]
        direction TB
        subgraph Native["Native IntelliJ 层（纯 Java 21，0 延迟，离线可用）"]
            Lang["LinLanguage & LinFileType (*.lin)"]
            Lex["LinLexer（全量 0.21.0 词法 + 状态栈）"]
            Parse["LinParserDefinition（轻量声明/块 PSI）"]
            HL["LinSyntaxHighlighter & LinColorSettingsPage"]
            Edit["LinBraceMatcher / LinCommenter / LinQuoteHandler / LinFoldingBuilder"]
            Ann["LinSemanticAnnotator（语义着色 + 未使用 import/私有声明 + Quick-Fix）"]
            Nav["LinGotoDeclarationHandler（import / @Embed / prelude / 本地兜底）"]
            CfgNav["LinConfigGotoDeclarationHandler（lin.toml / lin.lock，零 TOML 插件依赖）"]
            Run["LinRunLineMarkerContributor（Main / @Test / @Bench + 可点击控制台）"]
            Tpl["Live Templates（14 个高频模板）"]
        end

        subgraph LSP["LSP4IJ 协同层（<languageMapping language='Lin'>）"]
            LspConn["LinLanguageServerFactory / LinLanguageServer"]
            LspBin["lin lsp 子进程（CONSOLE 环境 + realpath 规范化）"]
        end

        Settings["LinSettings & LinConfigurable（实时探测路径/版本 + 保存即自动重启 LSP）"]
    end

    Lang --> Lex --> Parse
    Parse --> HL
    Parse --> Edit
    Parse --> Ann
    Parse --> Nav
    Parse --> Run
    Lang -.->|"languageMapping"| LspConn --> LspBin
    Settings --> LspConn
```

### 2.2 职责划分表

| 能力域 | 归属层 | 说明 |
| :--- | :--- | :--- |
| 基础词法着色与配色设置 | Native (`LinLexer` + `LinSyntaxHighlighter` + `LinColorSettingsPage`) | 打开文件即生效，支持明/暗主题自定义 |
| 注释、括号匹配、引号配对、代码折叠 | Native (`LinCommenter` / `LinBraceMatcher` / `LinQuoteHandler` / `LinFoldingBuilder`) | 支持嵌套 `/* /* */ */`、多行/原始字符串、`def`/`fun`/`struct`/`enum`/`trait`/`asm` 块折叠 |
| 完整类型推导诊断（`LEX`/`SYN`/`SEM`） | `lin lsp` via LSP4IJ | 复用编译器权威语义检查 |
| `WARN001`（不可达）、`WARN002`（未使用局部变量）、`WARN003`（`@Deprecated`） | `lin lsp` via LSP4IJ | 由 `lin lsp` 下发 `DiagnosticTag.Unnecessary` / `Deprecated`，LSP4IJ 自动灰显/删除线 |
| 非激活 `@When` / `@file:When` 灰显 | `lin lsp` via LSP4IJ | 由 `lin lsp` 按宿主目标计算范围并下发 `severity=4` + `tags=[1]` |
| 类型感知跳转（方法/字段/局部变量/链式 `a.b().c`/`a?.b`/闭包/泛型/隐式 `.Variant`） | `lin lsp` via LSP4IJ（主）+ Native（兜底） | LSP 就绪时精准跳；LSP 未就绪/半写状态时 Native 同文件/同模块兜底 |
| `import` 路径 / `@Embed` / `prelude` 跳转 | Native (`LinGotoDeclarationHandler`) | 补齐 `lin lsp` 暂未覆盖的文件路径与 `lin-prelude://` 盲区 |
| `lin.toml` / `lin.lock` 依赖与路径跳转 | Native (`LinConfigGotoDeclarationHandler`) | 零 `org.toml.lang` 硬依赖，IDEA/GoLand 全通用 |
| 查找引用、跨文件重命名、悬停文档（含 `///`）、补全（`.`/`BuildTarget.*`/`.Variant`/`asm`）、结构视图、格式化（`lin fmt`） | `lin lsp` via LSP4IJ | 直接复用 `lin lsp` 已实现能力 |
| 语义着色（`var` vs `let`、参数、字段、常量、`@file:Attr`、`.Variant`、类型别名） | Native (`LinSemanticAnnotator`) | 弥补 `lin lsp` 暂无 `semanticTokens` 的空缺 |
| 未使用 `import` / 选择性导入子项检测 + Quick-Fix | Native (`LinSemanticAnnotator`) | 弥补 `lin lsp` 暂无 `WARN004` 的空缺 |
| 未使用私有顶层函数/常量检测（同目录跨文件保守校验） | Native (`LinSemanticAnnotator`) | 仅在同目录全部 `.lin` 均无引用时灰显，杜绝误报 |
| Gutter Run/Test/Bench 按钮与可点击报错控制台 | Native (`LinRunLineMarkerContributor`) | 识别 `fun Main()`、`@Test`、`@Bench` |
| 代码模板 | Native (`defaultLiveTemplates`) | 14 个高频模板（见 §6.2） |

### 2.3 去重与防冲突协议

为防止 Native 层与 LSP4IJ 层产生重复波浪线、重复提示或相互覆盖，严格遵循以下协议：

1. **诊断去重**：
   - `WARN001`（不可达代码）、`WARN002`（未使用局部变量）、`WARN003`（`@Deprecated`）、非激活 `@When` **统一由 `lin lsp` 上报**。
   - Native `LinSemanticAnnotator` 仅在 **LSP4IJ 当前文件未处于运行/就绪态** 时，才启用本地轻量级作用域分析作为未使用局部变量的临时兜底；一旦 LSP 就绪立即退让，避免出现双份灰显/双份警告。
   - **未使用 `import` 与未使用私有顶层声明**是 `lin lsp` 当前完全缺失的检查项，始终由 Native `LinSemanticAnnotator` 负责，不会与 LSP 冲突。
2. **跳转去重**：
   - `LinGotoDeclarationHandler` 仅在光标位于以下位置时主动返回目标：① `import` 路径或选择性导入子项；② `@Embed("...")` 字符串字面量；③ `prelude` 内建符号（当 LSP 无法解析 `lin-prelude://` 时接管）；④ LSP 未启动/离线状态下的本文件与同模块声明。其余方法/字段/变量调用交由 LSP4IJ 处理，避免弹出重复候选列表。
3. **设置变更自动重启 LSP**：
   - 在 `LinConfigurable.apply()` 保存新的 `executablePath` 后，主动调用 LSP4IJ 公共 API 重启当前打开项目的 `linLsp` 服务（`LanguageServerManager.getInstance(project).start("linLsp")` / `stop("linLsp")`——实施前需在 `0.30.3` 与 `0.31.1` 双版本验证公开签名），无需用户手动打开 **LSP Consoles** 点重启。
   - `LinConfigurable` 界面实时回显当前生效的 `lin` 可执行文件路径（标注来源，如 `configured` / `workspace lin/` / `$LIN_HOME` / `~/.lin` / `PATH`）与 `lin --version` 输出；探测失败时给出红色警示与配置提示。

---

## 3. Lin 0.21.0 全量语法与语法糖设计

严格对齐 `lin/docs/spec.md`（0.21.0），在原生 `LinLexer`（手工实现状态机，支持 IntelliJ 增量重词法化，零外部生成器依赖）与 `LinParserDefinition` 中完整覆盖以下特性。

### 3.1 词法规则全覆盖

#### 3.1.1 四类注释
- **行注释**：`//` 至行尾（`LINE_COMMENT`）。
- **条目文档注释**：`///` 至行尾（`DOC_COMMENT`），**严格排除 `////` 及以上**（`////` 归为普通 `LINE_COMMENT`）。
- **文件/模块文档注释**：`//!` 至行尾（`FILE_DOC_COMMENT`）。
- **块注释**：`/* ... */`（`BLOCK_COMMENT`），维护 `blockCommentDepth` 栈以**正确支持任意层嵌套**（如 `/* outer /* inner */ still outer */`）。

#### 3.1.2 关键字与特殊词素
- **30 个保留关键字**：`asm` `box` `break` `const` `continue` `def` `defer` `else` `enum` `fixed` `for` `fun` `if` `import` `in` `internal` `let` `match` `panic` `pub` `recover` `return` `select` `self` `spawn` `struct` `trait` `try` `unsafe` `var`。
- **2 个布尔字面量**：`true`、`false`（`BOOLEAN_LITERAL`）。
- **5 个上下文关键字**（词法仍记为 `IDENT` 或专用上下文高亮，不在非语法位置误着色为关键字）：
  - `type`：顶层（可选 `pub`/`internal` 后）且紧跟标识符 + `[` 或 `=`（非 `==`）的透明类型别名声明。
  - `as`：`import` 别名位置及表达式 `expr as Type`。
  - `where`：`trait`、`def`、`fun` 泛型约束子句。
  - `dyn`：Trait 对象类型 `dyn Trait`。
  - `file`：文件级注解 `@file:Attr`。
- **特殊标识符**：`_`（通配/丢弃）、`Self`（接收者类型，独立高亮）、`BuildTarget`（编译期目标常量命名空间）。
- **Unicode UAX #31 标识符**：允许非 ASCII 的 `Character.isJavaIdentifierStart`/`isUnicodeIdentifierStart` 与 `isUnicodeIdentifierPart` 子集，兼容如 `排序[I64](xs)`、`列表[i].name` 等中文/Unicode 标识符，同时严格拒绝 emoji 与零宽字符。

#### 3.1.3 字符串、扩展原始字符串、嵌套内插与字节串
`LinLexer` 使用轻量级**状态栈（Deque）**，精确记录当前字符串分隔符的 `#` 个数（`hashCount`）、是否多行（`isTriple`）、是否字节串（`isBytes`）及内插花括号深度（`braceDepth`）：

| 字面量形式 | 转义触发 | 内插触发 | 换行规则 |
| :--- | :--- | :--- | :--- |
| `"..."` | `\` | `${expr}` | 单行 |
| `"""..."""` | `\` | `${expr}` | 多行 |
| `#"..."#` / `##"..."##` | `\` + N 个 `#` | `$` + N 个 `#` + `{expr}` | 单行 |
| `#"""..."""#` | `\` + N 个 `#` | `$` + N 个 `#` + `{expr}` | 多行 |
| `b"..."` / `b#"..."#` | `\` + N 个 `#`（仅字节转义） | **不支持内插** | `N==0` 单行，`N>0` 允许多行 |
| `'...'` / `b'...'` | 字符/字节转义 | 不支持 | 单行 |

- **嵌套内插支持**：进入 `${expr}` / `$#{expr}` 时将 `INTERP_EXPR` 压栈，内部可自由嵌套普通/原始字符串、结构体字面量 `{ ... }`、闭包 `{ x => ... }` 与次级内插，直至匹配的 `}` 弹出回到外层字符串状态。
- **裸 `$` 处理**：如 `"$100"`、`"$HOME"` 作为普通字符串内容保留，不高亮为内插。
- **转义序列高亮**：`\n` `\r` `\t` `\\` `\"` `\'` `\$` `\0` `\xHH` `\u{H...}` 单独赋予 `STRING_ESCAPE` token。

#### 3.1.4 全数值字面量（含 0.21.0 `i128/u128/f16`）
- 进制前缀（严格小写）：`0x`（十六进制）、`0b`（二进制）、`0o`（八进制）、十进制；数字序列内允许 `_` 分隔符。
- 整数后缀：`i8` `i16` `i32` `i64` `i128` `isize` `u8` `u16` `u32` `u64` `u128` `usize`。
- 浮点后缀：`f16` `f32` `f64`（十进制整数如 `1f16`、`1f32` 直接识别为浮点；十六进制浮点如 `0x1.8p-1f32` 要求包含 `p`/`P` 指数）。
- **关键边界切分**（不得误吞）：
  - `1..10` / `1..=10` → `INT(1)` + `DOTDOT(..)` / `DOTDOTEQ(..=)` + `INT(10)`
  - `1.ToString()` → `INT(1)` + `DOT(.)` + `IDENT(ToString)` + `(` + `)`
  - `1.0f16.ToString()` → `FLOAT(1.0f16)` + `DOT(.)` + `IDENT(ToString)` + `(` + `)`

#### 3.1.5 42 个运算符与语法糖 Token
严格按最长匹配原则切分：
- **三字符**：`<<=` `>>=` `...` `..=`
- **二字符**：`..` `=>` `==` `->` `-=` `!=` `<=` `<<` `<-` `>=` `>>` `&&` `||` `??` `?.` `?[` `+=` `*=` `/=` `%=` `&=` `|=` `^=`
- **一字符**：`+` `-` `*` `/` `%` `=` `<` `>` `!` `&` `|` `^` `~` `.` `?`
- **标点**：`(` `)` `{` `}` `[` `]` `,` `:` `@` `;`

并确保以下语法糖在词法、轻量 PSI 与语义着色层均得到正确识别与区分：
- **可选链与空合并**：`?.`、`?[`、`??`、`?T`、`??T`（类型位置拆解语义兼容）
- **错误传播**：`T ! E`、`try expr`
- **通道与并发**：`<-`、`spawn`、`select`
- **指针与引用**：`^T`（托管引用）、`*T`（裸指针）
- **匿名值构造**：`.{ field: expr; ... }`、` .(e1, e2)`
- **隐式枚举变体**：`.Variant`（高亮为枚举变体，与字段访问区分）
- **嵌套元组下标**：`.0`、`.0.1`
- **注解与文件级注解**：`@Attr`、`@Attr(...)`、`@mod.Attr(...)`、`@file:NoGC`、`@file:Bare`、`@file:Unsafe`、`@file:When(...)`
- **循环标签**：`label: for ...`、`break label`、`continue label`
- **Trailing Lambda**：`Run { => ... }`、`Fold(0) { acc, x => ... }`
- **Phase 2 内联汇编**：`asm (.Pure, .NoReturn, var x, out y) { ... }`
  - 选项括号内：`.Pure` / `.NoReturn` 标为 `ASM_OPTION`，`var` / `out` 标为 `KEYWORD`，绑定变量标为 `LOCAL_VARIABLE` / `MUTABLE_VARIABLE`；
  - 汇编块内：支持 `${placeholder}` 占位符（可跳转/重命名/着色）、伪指令（`.byte` / `.align` / `.section` / `.global` 等）、标签（`loop:`、`1:`、`1b`/`1f`）、指令助记符、以及 x86_64 / ARM64 / RISC-V / LoongArch 常见寄存器高亮。

### 3.2 `LinColorSettingsPage` 配色属性表

所有 `TextAttributesKey` 均继承 `DefaultLanguageHighlighterColors` 标准回退键，确保在 Darcula、Islands Dark、Light、New UI 下都具备良好对比度：

| 属性键 | 显示名称 | 默认回退键 | 适用场景 |
| :--- | :--- | :--- | :--- |
| `LIN_KEYWORD` | Keyword | `KEYWORD` | 30 个保留关键字与生效的上下文关键字 |
| `LIN_LINE_COMMENT` | Line comment | `LINE_COMMENT` | `// ...`、`//// ...` |
| `LIN_BLOCK_COMMENT` | Block comment | `BLOCK_COMMENT` | `/* ... */`（含嵌套） |
| `LIN_DOC_COMMENT` | Doc comment | `DOC_COMMENT` | `/// ...`、`//! ...` |
| `LIN_STRING` | String | `STRING` | `"..."`、`"""..."""`、`#"..."#`、`b"..."` |
| `LIN_STRING_ESCAPE` | String escape | `VALID_STRING_ESCAPE` | `\n`、`\xHH`、`\u{...}` |
| `LIN_INTERPOLATION` | String interpolation braces | `OPERATION_SIGN` | `${`、`$#{`、`}` |
| `LIN_NUMBER` | Number | `NUMBER` | 十进制/进制整数、浮点与后缀 |
| `LIN_BOOLEAN` | Boolean | `KEYWORD` | `true`、`false` |
| `LIN_OPERATOR` | Operator | `OPERATION_SIGN` | 运算符与语法糖（`?.`、`??`、`<-`、`=>` 等） |
| `LIN_ATTRIBUTE` | Attribute | `METADATA` | `@When`、`@Test`、`@file:NoGC` 等 |
| `LIN_BUILTIN_TYPE` | Built-in type | `PREDEFINED_SYMBOL` | `I8..I128`、`U8..U128`、`F16..F64`、`Bool`、`Char`、`String`、`Unit`、`List`、`Map`、`Option`、`Result`、`Self` 等 |
| `LIN_TYPE_NAME` | Type / Struct / Enum / Trait | `CLASS_NAME` | 声明及引用处自定义类型、别名 |
| `LIN_ENUM_VARIANT` | Enum variant | `CONSTANT` | `.Some`、`.None`、`Color.Red` |
| `LIN_FUNCTION_DECL` | Function declaration | `FUNCTION_DECLARATION` | `fun Foo` |
| `LIN_FUNCTION_CALL` | Function / Method call | `FUNCTION_CALL` | `Foo()`、`x.Bar()` |
| `LIN_CONST` | Constant | `CONSTANT` | `const MAX`、`BuildTarget.OS` |
| `LIN_PARAMETER` | Parameter | `PARAMETER` | 函数/闭包形参 |
| `LIN_LOCAL_VAR` | Immutable variable (`let`) | `LOCAL_VARIABLE` | `let x = ...` |
| `LIN_MUTABLE_VAR` | Mutable variable (`var`) | `LOCAL_VARIABLE` + 下划线 | `var x = ...` 与 `var` 参数（视觉一眼区分可变性） |
| `LIN_FIELD` | Struct field | `INSTANCE_FIELD` | 结构体字段声明与 `.field` 访问 |
| `LIN_LABEL` | Loop label | `LABEL` | `outer: for`、`break outer` |
| `LIN_ASM_MNEMONIC` | Assembly mnemonic | `FUNCTION_CALL` | `asm` 块指令助记符 |
| `LIN_ASM_DIRECTIVE` | Assembly directive | `METADATA` | `asm` 块 `.byte`/`.align` 等 |
| `LIN_ASM_REGISTER` | Assembly register | `INSTANCE_FIELD` | `rax`、`x0`、`a0`、`v0` 等 |
| `LIN_ASM_OPTION` | Assembly option | `CONSTANT` | `.Pure`、`.NoReturn` |
| `LIN_UNUSED` | Unused symbol | `LIKE_UNUSED_SYMBOL` | 未使用 `import` / 选择性导入项 / 私有声明 / 局部变量兜底 |
| `LIN_DEPRECATED` | Deprecated symbol | `LIKE_DEPRECATED` | `@Deprecated`（LSP 优先） |

配色设置页提供覆盖全部语法糖的完整示例预览（含 `//!`、`@file:When`、`import`、`struct`、`enum`、`def`、`let`/`var`、`?.`/`??`/`try`、`.{}`、`.Variant`、`#"..."#` 内插、Unicode 标识符、`lbl: for`、Trailing Lambda、`asm` 块）。

---

## 4. 跳转与导航体系

### 4.1 `.lin` 源码跳转分层（`Ctrl+Click` / `Cmd+Click` / `Cmd+B`）

| 跳转目标 | 处理层 | 解析规则与回退策略 |
| :--- | :--- | :--- |
| 方法、字段、局部变量、参数、闭包参数、泛型、隐式 `.Variant`、`a.b().c`、`a?.b` | **LSP4IJ (`lin lsp`)** | 复用编译器类型推导与 `LspFindSymbolAtWithState`，精准区分重载/扩展方法/阴影遮蔽 |
| `import std.os` / `import core.mem` | **Native** | 按 `$LIN_HOME`（或探测到的 `lin` 可执行文件所在目录向上推导的 sysroot）解析 `<sysroot>/std/os` 或 `<sysroot>/core/mem`：若目录下有同名 `<mod>.lin` 则跳该文件，否则跳目录内按字典序首个非测试 `.lin` 文件（或定位到目录节点） |
| `import <self_pkg>.sub` | **Native** | 读取最近祖先 `lin.toml` 的 `[package].name` 与 `entry`（默认 `src`），映射至 `<pkg>/<entry>/sub`（回退 `<pkg>/sub`） |
| `import <dep>.sub` | **Native** | 读取 `lin.toml` `[dependencies]` 别名或包名映射，按 §4.2 依赖解析顺序定位目标包目录再拼接 `sub` |
| `import mod { Sym as Alias }` 中的 `Sym` | **Native** | 解析到 `mod` 目录后扫描导出声明，直跳 `Sym` 所在 `.lin` 文件及精确行号 |
| `@Embed("path")` / `@Embed("path", optional: true)` | **Native** | 相对当前 `.lin` 文件所在目录解析路径；若含 glob（如 `assets/**/*.txt`）则跳至 glob 静态前缀目录；忽略绝对路径与 `..` 越界路径 |
| `prelude` 内建符号（`String`/`List`/`Slice`/`Map`/`Set`/`Option`/`Result`/`Println` 等） | **Native**（补齐 LSP 盲区） | 当 `lin lsp` 返回 `null`（因为其屏蔽了 `lin-prelude://`）时，直跳 `<sysroot>/core/prelude/prelude.lin` 或 `<sysroot>/std/prelude/prelude.lin` 对应声明行 |
| 本文件/同模块符号（LSP 未启动或语法半写完） | **Native**（兜底） | 仅在 LSP 未处于就绪态时启用，基于轻量 PSI 快速定位本文件或同目录非测试 `.lin` 声明 |

### 4.2 `lin.toml` 与 `lin.lock` 导航（零 `org.toml.lang` 硬依赖）

注册通用 `LinConfigGotoDeclarationHandler`（`order="first"`），在 `getGotoDeclarationTargets` 中先判断文件名是否为 `lin.toml` 或 `lin.lock`（否则立即返回 `null`，零性能开销）。采用轻量级节（section）与键值行解析，覆盖以下全部引用：

#### A. `lin.toml`
| 所在节 / 字段 | 示例 | 跳转目标 |
| :--- | :--- | :--- |
| `[package].entry` | `entry = "src"` | `<pkg>/src/`（若为单文件则跳该 `.lin`，若目录内含 `main.lin` 优先打开） |
| `[dependencies]` / `[dev-dependencies]` 的 `path` | `foo = { path = "../foo" }` | 解析 `<pkg>/../foo/lin.toml`（若无则跳目录） |
| `[dependencies]` / `[dev-dependencies]` 的注册表包名 | `"lin-community/bytes" = ">=0.3.5"` 或 `json_schema = { pkg = "lin-community/json-schema", version = ">=0.1.2" }` | **按以下优先级解析**：<br>① 同级目录 `<pkg>/../<name>/lin.toml`（完美适配 `lin-community` 聚合工作区，且可兼容 `<parent>/showcase/<name>`）<br>② 项目内 `<pkg>/.lin/deps/<owner>/<name>/lin.toml`<br>③ 全局缓存 `~/.lin/cache/pkg/<owner>/<name>/<locked_ver>/lin.toml`（优先取 `lin.lock` 中锁定版本，否则取匹配最高 SemVer）<br>④ 同目录 `lin.lock` 中对应 `[[package]]` 的 `name = "<owner>/<name>"` 行 |
| `[[generators]]` 的 `path` / `entry` / `inputs` | `entry = "gen/main.lin"`、`inputs = ["proto/*.proto"]` | 相对 `<pkg>` 解析目标文件/目录（glob 跳静态前缀目录） |

#### B. `lin.lock`
- 在 `[[package]]` 块内点击 `name = "owner/name"` 或 `version = "..."`：按上述 ①→②→③ 规则直跳对应包的 `lin.toml`。
- 在 `source = "path+..."` 或 `path = "..."` 上点击：直接跳对应本地路径的 `lin.toml`。

---

## 5. 已使用 / 未使用变量区分与语义增强

为了做到「一眼分清已使用与未使用、可变与不可变，且绝不误报」，采用分层策略：

| 类别 | 视觉表现 | 判定来源 | 防误报规则 |
| :--- | :--- | :--- | :--- |
| **可变变量 `var` 与 `var` 参数** | `LIN_MUTABLE_VAR`（默认带细下划线） | Native (`LinSemanticAnnotator`) | 仅匹配 `var x` 声明、同一作用域内对该 `x` 的读写引用及 `var x` 参数传递处；`let` 遮蔽后立即恢复为 `LIN_LOCAL_VAR` |
| **不可变变量 `let`** | `LIN_LOCAL_VAR`（无下划线） | Native | 区分参数（`LIN_PARAMETER`）、常量（`LIN_CONST`）与局部变量（`LIN_LOCAL_VAR`） |
| **未使用局部变量 / 参数** | `LIKE_UNUSED_SYMBOL`（灰显） | **LSP4IJ (`WARN002`) 主路径** + Native 离线兜底 | 排除 `_` 与 `_` 前缀变量；排除 `asm` 块 `${x}` 占位符与字符串内插 `${x}` 引用；排除被闭包 / `defer` / `spawn` 捕获的变量；LSP 就绪时 Native 自动退让防双份告警 |
| **未使用 `import` 与选择性导入项** | `LIKE_UNUSED_SYMBOL`（灰显）+ **Quick-Fix** | Native (`LinSemanticAnnotator`) | 扫描本文件词法 Token（含 `${...}`、`asm` `${...}` 与 `@mod.Attr` 注解前缀）：<br>• `import a.b` / `import a.b as x`：检查 `x` 是否作为限定前缀 `x.` 或 `@x.` 出现；<br>• `import a.b { Foo; Bar as Baz }`：逐项检查 `Foo` / `Baz` 是否出现；<br>• **保守放行**：若同目录还有其他 `.lin` 且文件内包含仅作扩展方法生效的 `import`（如无法 100% 确定某模块是否提供扩展方法），当文件中出现 `.Method(` 调用且该 `import` 在同包目录下定义了同名 `def ... { fun Method(...) }` 时**标记为已使用**，避免误报扩展方法导入！<br>• 提供 **Quick-Fix**：「Remove unused import」/「Remove unused imported symbol」 |
| **未使用私有顶层函数 / 常量** | `LIKE_UNUSED_SYMBOL`（灰显） | Native (`LinSemanticAnnotator`) | **严格保守白名单**：<br>• 仅检查无 `pub` 与无 `internal` 的顶层 `fun` / `const` / `let`；<br>• 跳过 `Main`、`_*` 前缀、以及带 `@Test`/`@Bench`/`@Export`/`@Extern`/`@Used`/`@PanicHandler`/`@Interrupt`/`@Naked`/`@Weak`/`@When`（非当前宿主分支）的声明；<br>• **跨同目录校验**：必须扫描当前目录全部 `.lin` 文件（排除语法错误且含 `*_test.lin`），确认没有任何同名标识符引用（含字符串内插、`asm` 占位符）才标灰显；目录文件数 > 128 时跳过跨文件扫描以保证性能 |
| **已废弃项 (`@Deprecated`)** | `LIKE_DEPRECATED`（删除线） | `lin lsp` (`WARN003`) | 直接由 LSP4IJ 渲染 |
| **非激活 `@When` / `@file:When`** | 灰显（`severity=4` + `tags=[1]`） | `lin lsp` | 直接由 LSP4IJ 渲染，按宿主 `target.HostTargetSpec()` 计算 |

---

## 6. 编辑体验与工程效率打磨

### 6.1 基础编辑体验
- **代码折叠（`LinFoldingBuilder`）**：
  - 顶层连续 `import` 块折叠为 `import ...`；
  - `fun` / `def` / `struct` / `enum` / `trait` / `match` / `select` / `asm` / `@Attr { ... }` 花括号块；
  - 连续多行 `//` / `///` 注释块与 `/* ... */` 块注释；
  - 多行原始字符串 `"""..."""` / `#"""..."""#`。
- **括号匹配（`LinBraceMatcher`）**：`()`、`[]`、`{}` 匹配与结构体/代码块高亮。
- **注释快捷键（`LinCommenter`）**：`Cmd+/` 使用 `//`，`Cmd+Option+/` 使用 `/* ... */`（正确兼容嵌套注释）。
- **引号/括号补全（`LinQuoteHandler`）**：`"`、`'` 自动配对与跳过。

### 6.2 Live Templates（14 个高频模板）
在 `src/main/resources/liveTemplates/Lin.xml` 中注册（绑定 `LIN` 上下文）：

| 缩写 | 展开模板 |
| :--- | :--- |
| `fun` | `fun $NAME$($PARAMS$) -> $RET$ { ... }` |
| `pfun` | `pub fun $NAME$($PARAMS$) -> $RET$ { ... }` |
| `test` | `@Test\nfun Test$NAME$(t: ^testing.Test) { ... }` |
| `bench` | `@Bench\nfun Bench$NAME$(b: ^testing.Bench) { ... }` |
| `main` | `fun Main() { ... }` |
| `struct` | `struct $NAME$ { ... }` |
| `enum` | `enum $NAME$ { ... }` |
| `trait` | `trait $NAME$ { ... }` |
| `def` | `def $TYPE$ { ... }` |
| `deftr` | `def $TYPE$: $TRAIT$ { ... }` |
| `match` | `match $EXPR$ { ... }` |
| `iflet` | `if let $PAT$ = $EXPR$ { ... }` |
| `defer` | `defer { ... }` |
| `asm` | `asm (.Pure, out $OUT$) { ... }` |

### 6.3 Gutter 运行按钮与可点击报错控制台
- `LinRunLineMarkerContributor` 在以下声明行左侧 gutter 绘制运行图标：
  - `fun Main()` → **Run `Main`**（执行 `<lin> run <pkg_or_file>`）
  - `@Test` 函数 → **Run Test `<fnName>`**（执行 `<lin> test --filter <fnName>`）
  - `@Bench` 函数 → **Run Bench `<fnName>`**（执行 `<lin> bench --filter <fnName>`）
- 工作目录自动取最近祖先 `lin.toml` 所在目录（无 `lin.toml` 则取当前文件所在目录）。
- 控制台输出挂载 `RegexpFilter`，匹配 `path/to/file.lin:line:col` 与 `path/to/file.lin:line`，点击直跳对应源码行/列。

### 6.4 `lin` 可执行文件探测策略（保持并强化现有实现）
优先级严格如下（全部命中结果均经 `toRealPath()` 规范化，防止软链启动找不到 `std/`、`core/`）：
1. **Settings | Tools | Lin** 手动配置路径
2. `<workspace>/.lin/bin/lin(.exe)`
3. `<workspace>/lin/.lin/bin/lin(.exe)`（适配 `lin-community` 聚合工作区；不扫描无关子目录）
4. 向上最多 3 层父目录的 `<parent>/lin/.lin/bin/lin(.exe)`（适配单独打开某个社区包仓库）
5. `$LIN_HOME/bin` → `$LIN_HOME/.lin/bin` → `$LIN_HOME/toolchains/<default_toolchain>/bin`（拒绝 `/`, `\`, `.`, `..` 路径穿越）→ `$LIN_HOME/toolchains/<highest-semver>/bin`
6. `~/.lin/bin` → `~/.lin/toolchains/<default_toolchain>/bin` → `~/.lin/toolchains/<highest-semver>/bin`
7. `PATH`（命中后同样 `canonicalize`）
8. 兜底返回 `lin` / `lin.exe`

---

## 7. 上游 `lin lsp` 可选协同演进（非阻塞）

本规范的所有能力均可在 **不修改上游 `linlang-dev/lin`** 的前提下独立落地；以下 3 项作为后续向官方仓库提 Issue/PR 的可选增强：

1. **`textDocument/definition` 返回精确列号与符号长度**（当前 `lsp.lin:3890` 固定返回 `character: 0`）：补齐后跨文件跳转光标可直接落在符号名上。
2. **原生 `textDocument/semanticTokens` 与 `textDocument/inlayHint`**：可下发精确类型推导后的变量/参数/字段着色与 `let` 推导类型提示（Inlay Hints），届时插件可直接与 LSP4IJ 联动，进一步减少 Native 启发式分析。
3. **新增 `WARN004`（未使用 `import`）与 `lin-prelude://` 只读虚拟文档内容**：可将 `import` 检测彻底收敛为编译器单一真相源。

---

## 8. 分期实施路线图与验收门禁

### M1 — 核心原生语言骨架（消除 TextMate 与崩溃隐患）
- 修正 `gradle.properties` `platformVersion=2024.3.7`（HTTP 200 验证）。
- 移除 `plugin.xml` 中的 `org.jetbrains.plugins.textmate` 依赖与 `LinTextMateBundleProvider` / `src/main/resources/textmate/`。
- 实现 `LinLanguage`、`LinFileType`、`LinIcons`、`LinTokenTypes`、`LinLexer`（全量 0.21.0 词法 + 嵌套注释 + `#` 计数原始字符串 + 嵌套内插 + 全数值后缀 + 42 运算符 + Phase 2 `asm`）、`LinParserDefinition`（轻量声明/块 PSI）、`LinSyntaxHighlighter`、`LinColorSettingsPage`、`LinBraceMatcher`、`LinCommenter`、`LinQuoteHandler`、`LinFoldingBuilder`。
- LSP4IJ 改为 `<languageMapping language="Lin" serverId="linLsp" languageId="lin"/>`。
- `LinConfigurable` 增加实时探测路径/版本显示 + 保存后自动重启 LSP。
- **M1 门禁**：`./gradlew clean test buildPlugin` 全绿；`LinLexerTest` 覆盖 §3.1 全部语法糖边界；字节码审计 0 `.kotlin_module`、0 `kotlin/` 引用、`require-restart="true"` 生效。

### M2 — 全链路跳转与已使用 / 未使用语义
- 实现 `LinGotoDeclarationHandler`（`import`、`@Embed`、`prelude`、离线本文件/同模块兜底）。
- 实现 `LinConfigGotoDeclarationHandler`（`lin.toml`、`lin.lock`，零 TOML 插件依赖）。
- 实现 `LinSemanticAnnotator`（`var` vs `let`、参数/字段/常量/`.Variant`/`@file:Attr`/`asm` 着色；未使用 `import` & 选择性导入子项灰显 + 扩展方法保守放行 + Quick-Fix；跨同目录保守校验的未使用私有顶层声明；LSP 离线时局部变量未使用兜底）。
- **M2 门禁**：新增 `LinGotoDeclarationTest`、`LinConfigGotoTest`、`LinSemanticAnnotatorTest` 全绿，特别校验多文件同模块函数不误报、扩展方法 `import` 不误报、`lin.toml`/`lin.lock` 全部跳转分支精确命中。

### M3 — 运行体验、模板与四端强验证
- 实现 `LinRunLineMarkerContributor`（`Main`、`@Test`、`@Bench`）与可点击报错控制台（`RegexpFilter`）。
- 添加 `src/main/resources/liveTemplates/Lin.xml`（14 个模板）。
- 更新 `README.md`、`README.zh-CN.md`、`CHANGELOG.md`、`.github/workflows/ci.yml`。
- 运行全量校验：
  ```bash
  ./gradlew clean test buildPlugin
  ./gradlew verifyPlugin -PverifyMatrix=true -PverifyLocalIdes="/Applications/IntelliJ IDEA.app,/Applications/GoLand.app"
  ```
- **M3 终验收门禁**：
  - `IC-243.x`（IntelliJ IDEA 2024.3.7）→ **0 compatibility / 0 internal / 0 missing dependency**
  - `IU-253.x`（IntelliJ IDEA 2025.3.6.4）→ **0 compatibility / 0 internal / 0 missing dependency**
  - `IU-263.9005.84`（本机 IntelliJ IDEA 2026.3.2）→ **0 compatibility / 0 internal / 0 missing dependency**
  - `GO-263.9005.82`（本机 GoLand 2026.3.2）→ **0 compatibility / 0 internal / 0 missing dependency**
  - 所有目标均确认 **Plugin requires IDE restart**。
  - 产出最终可安装产物：`build/distributions/intellij-lin-0.2.0.zip`（本机实测通过后再决定是否建库推送 GitHub 与收录 `awesome-lin`）。
