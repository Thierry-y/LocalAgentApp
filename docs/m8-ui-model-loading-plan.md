# M8：界面美化 + 模型手动加载 + 日/夜主题

> 状态：代码完成；`:app:assembleDebug`、`:app:testDebugUnitTest`、`:app:lintDebug` 通过，等待真机验收。
> 回滚锚点：`pre-m8-ui`（改前 HEAD 在远端）。

## 1. 本次目标

1. 全 App 视觉统一：品牌色（浅色/深色两套）、圆角卡片、底部导航、状态条与设置页重做。
2. 模型改为用户手动加载：进入 App 时询问一次（「加载」/「稍后」）；设置页可改模型、后端、上下文长度后加载；各功能页缺模型时提示并可一键加载。
3. 加载进度：加载状态带阶段与进度条（估算值）。
4. 外观：跟随系统 / 浅色 / 深色，持久化并即时生效。
5. 首次使用且没有任何模型时，显示模型下载安装引导，选完文件后自动复制、检查并选中。
6. 聊天 Markdown 支持表格与常见 LaTeX 数学公式，嵌套列表不再露出 `*`。

## 2. 设计要点

### 2.1 全局设置（`core/settings/AppSettingsStore.kt`）

- `themeMode`：`SYSTEM` / `LIGHT` / `DARK`，存 SharedPreferences。
- `backend`：`GPU` / `CPU`，默认 GPU。
- `contextTokens`：候选 `2048 / 4096 / 8192`，默认 4096（真机已验证），非法值回落到 4096。设置页只显示当前模型支持的档位（例如 Gemma4 上限 4096 时只显示 2048/4096）。
- 记录每个「模型 + 后端」上次成功加载耗时，只用于进度条估算，不是精确值。

### 2.2 不再自动加载

- 删除聊天、短信摘要、回复、Gmail、QQ 服务启动/收消息时的自动 `llm.load` 调用；QQ 运行时只检查状态，未加载时跳过该轮消息并标记 `MODEL_UNAVAILABLE`。
- 唯一加载入口：
  1. 启动时的询问弹窗（`RootViewModel` + `MainActivity`）；
  2. 设置页的「加载模型」；
  3. 各功能页顶部 `ModelStatusStrip` 的「加载模型」。
- 未加载时功能动作（摘要/起草/邮件生成/QQ 开关）只提示「需要先加载模型」，不再偷偷加载。
- 启用 QQ 机器人时要求模型已 `Ready`；若服务已常驻但模型未加载，QQ 页状态条会提示加载，加载后下一轮消息自动可用。

### 2.3 加载状态与进度

- `LlmState.Loading(modelName, backend, phase, progress)`：`PREPARING` → `LOADING`；进度 0–1。
- LiteRT-LM 0.20.1 的 `Engine.initialize()` 是阻塞调用，没有原生进度回调；这里按上次加载耗时用 `1 - e^(-t/估计耗时)` 做平滑估算，到 0.92 封顶，Ready 后切完成。不要把它当精确百分比。
- 加载任务在进程级 `appScope` 启动，切页/转屏不会取消；取消协程仍会走 LocalLlm 的清理路径（关闭半初始化 Engine 并回到 Idle）。

### 2.4 上下文长度

- `LocalLlm` 读取 `AppSettingsStore.contextTokens`，按模型 `maxContextTokens()` 截断后传给 `EngineConfig(maxNumTokens = ...)`；实际值写入 `LlmState.Ready.contextTokens`。
- `ChatViewModel` 的 `ChatContextPlanner` 预算与 QQ 的上下文预算改用实际上下文长度；聊天输入框下方用量分母也改用实际值。
- 设置页在模型加载中/已加载时锁定后端与上下文长度，释放后才能改。

### 2.5 主题与导航

- `LocalAgentTheme(themeMode)` 使用自定义浅色/深色 scheme，不再用 Android 12 动态取色；`SideEffect` 同步状态栏/导航栏图标明暗。
- `M3` typography 只微调标题字重；`Shapes` 统一圆角。
- 底部导航：短信 / 对话 / 邮件 / QQ / 设置（`AppBottomBar` + `AppIcons`）。聊天、Gmail、QQ 不再从收件箱顶部文字按钮进入。
- 键盘弹出时隐藏底部导航；带输入框的页面用 `WindowInsets.ime` 避让；聊天页保留自己的 `imePadding()`。外层 Scaffold 与各内层 Scaffold 的 inset 已按这个约定处理，避免重复加导航栏高度。

### 2.6 功能页模型状态条（`ui/components/ModelStatusStrip.kt`）

- 就绪：一行显示模型 / 后端 / 上下文；
- 空闲：提示「使用 XX 前需要先加载本地模型」，给「加载模型」；
- 加载中：进度条 + 百分比 + 阶段；
- 失败：错误 + 重试 / 模型设置；
- 未选模型：给「模型设置」。

### 2.7 首次安装引导（`ui/onboarding/ModelInstallGuide.kt`）

- 当 `ModelStore` 既没有选中记录、`models/` 下也没有任何 `.litertlm` 时，启动先显示全屏引导，而不是直接进功能页。
- 引导内容：推荐模型 `gemma-4-E4B-it.litertlm`（约 3.5 GB）、打开 Hugging Face 下载页（`MainActivity.MODEL_DOWNLOAD_URL`，Gemma 许可必须在浏览器里人工接受）、下载完成后「安装已下载的模型」。
- 安装走系统文件选择器（SAF）；选完文件后 `ModelStore.importValidated()` 自动复制到 `filesDir/models/`、读 `ModelInfo` 元数据、删除无效副本并选中，然后自动切到「是否加载模型」确认（加载仍需用户点击，不违反手动加载约定）。
- 浏览器下载的文件在公共「下载」目录，Android scoped storage 不允许应用静默读取；因此**不内置绕过许可的自动下载，也不申请 MANAGE_EXTERNAL_STORAGE**。
- 没有选中记录但 `models/` 里已有模型文件时，`ModelStore.readSelected()` 自动回退到最新文件，不弹首次引导。

### 2.8 聊天 Markdown 数学与表格

- `MarkdownParser` 新增 `MarkdownBlock.Table`（表头/对齐/行）与行内/块级数学：`$...$`、`$$...$$`、`\(...\)`、`\[...\]`；表格分隔符要求 `| --- |` 形式，单元格可含数学片段或代码中的 `|`。
- `MathText` 是纯 Kotlin 的轻量 LaTeX 解析器，输出结构化 `MathSegment`（NORMAL / SUPERSCRIPT / SUBSCRIPT）：`\mathbb{C}` → ℂ、`\frac{a+b}{c}` → `(a+b)/c`、`x^2` 拆成 x + 上标 2、`\sum_{i=1}^{n}` 拆成 ∑ + 下标 i=1 + 上标 n，覆盖常见希腊字母/运算符/箭头/集合符号；矩阵环境按行输出，未知命令去掉反斜杠保留名字。
- 上下标由 `MarkdownContent` 用 `BaselineShift` + 缩小字号渲染，不再使用 Unicode 上下标字符（真机字体缺字形会显示方框），也不会把多字符上下标降级成 `_(...)`。双线体只映射常见的 ℂ/ℍ/ℕ/ℙ/ℚ/ℝ/ℤ，其余字母保持普通大写。
- `MarkdownContent` 渲染数学块（serif 字体、浅色底、可横向滚动）与表格（按内容估算列宽、表头底色、对齐、横向滚动）。
- 嵌套列表的缩进放宽到任意空格/Tab，先统一按平铺列表显示，避免用户看到 `*`；有序列表保留原始起始编号，避免被公式打断后每段都从 1 开始。
- 流式期间若表格分隔行或数学闭合符还没到，会先按普通文本显示；闭合后自动切换成对应块。
- 不新增依赖；不是完整 LaTeX 排版，复杂环境/多行分式会按线性文本近似。

## 3. 主要文件

- 新增：`core/settings/AppSettingsStore.kt`、`ui/RootViewModel.kt`、`ui/AppShell.kt`、`ui/components/AppIcons.kt`、`ui/components/ModelStatusStrip.kt`、`ui/onboarding/ModelInstallGuide.kt`、`domain/chat/MathText.kt`。
- 改：`ui/theme/*`、`domain/chat/MarkdownParser.kt`、`ui/chat/MarkdownContent.kt`、`core/llm/LlmState.kt`、`core/llm/LocalLlm.kt`、`core/llm/LlmLimits.kt`、`core/llm/ModelStore.kt`、`LocalAgentApplication.kt`、`MainActivity.kt`、`ui/probe/*`（变成「设置」页）、`ui/{chat,inbox,reply,gmail,qq}/*`、`data/qq/QqBotRuntime.kt`、`service/QqBotService.kt`、`res/values*/strings.xml`。
- 设置页已移除：SHA-256 校验、生成测试、工具调用测试、`当前模型最多支持…` / `4096 是当前真机验证值` 等开发/说明文字。`ModelStore.verify` 与 SHA 缓存一并删除。
- 未改：模型文件仍只放应用私有目录；没有新增依赖；没有把模型/凭据写进仓库。

## 4. 验证

### 4.1 已做（Agent）

```bash
GRADLE_USER_HOME="$PWD/.gradle-home" ANDROID_USER_HOME="$PWD/.android-home" \
  XDG_DATA_HOME="$PWD/build/xdg-data" \
  ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

构建、247 个 JVM 单测、lint 通过（0 失败）。

### 4.2 需要真机验收

1. 冷启动且已选模型、未加载：应先弹「加载本地模型？」；点「稍后」后进入任何页面都不自动加载，设置页/各页状态条仍可手动加载。
2. 冷启动且没有任何模型：显示首次安装引导；「打开下载页」能跳到 Hugging Face；浏览器下载后「安装已下载的模型」选文件，进度结束后自动选中并出现加载确认；点「稍后」能进入 App，且本次进程不再重复引导。
3. 检查启动弹窗点「加载」：弹窗内进度条从准备到加载推进；完成显示 Ready，其他页面状态条同步；切走页面加载不中断。
4. 设置页：切换跟随系统/浅色/深色立即生效、重启保留；后端 GPU/CPU 与上下文只有在未加载时可改；加载中/已加载时提示先释放；SHA 校验、生成测试、工具调用测试已不存在；4096 模型只显示 2048/4096；上下文说明文字已移除。
5. 逐页验证缺模型提示与一键加载：短信摘要、短信回复、Gmail（普通/Agent/写信）、QQ、AI 对话。
6. QQ：模型未加载时不能开启机器人；已在运行的服务在模型被释放后收到消息应跳过并显示模型不可用，而不是自己偷偷加载。
7. 底部导航/Insets：五个 Tab 切换；键盘弹出时底部导航隐藏、输入框不被遮挡；短信/邮件/QQ 页面在键盘打开后能滚到输入框；聊天页发送按钮贴着键盘。
8. 主题/系统栏：浅色/深色切换后状态栏、导航栏图标对比度正常；卡片、状态条、设置页、聊天输入框在两种主题下都可读。
9. 上下文长度 8192 只在模型声明支持时出现，仍未真机验证；默认仍 4096。若 OOM/加载失败，先回到 4096 记录日志再决定是否保留该档位。
10. 聊天数学/表格：让模型回答含 `$\mathbb{C}$`、`$R[G]$`、`\frac{a}{b}`、`\sum_{k=1}^{n}`、`\lim_{n \to \infty}` 和 3 列表格的问题，确认不再显示原始 LaTeX/竖线，上下标不再出现方框或 `_(...)`；`** 带空格的粗体 **` 也要看；嵌套列表、矩阵、宽表格横向滑动也检查。

### 4.3 已知限制

- 进度是估算值（见 §2.3），大模型/CPU 首次加载可能长时间停在 90% 左右直到完成。
- QQ 页面如果模型被其他任务占用/释放，状态条会如实显示；运行时不再自动重载。
- 首次下载模型必须在浏览器完成（Hugging Face 的 Gemma 许可需要用户接受，Android 也不允许应用静默读取浏览器下载到公共下载目录的文件）；应用在用户选出 .litertlm 后自动安装并选中，不会绕过许可或申请广泛存储权限。
- 数学公式是轻量近似（`MathText` + `BaselineShift`），不是完整 LaTeX 排版：复杂环境、多行分式、特殊字体字母可能仍显示为线性文本；表格很宽时需要横向滑动。
- 本次不涉及 Gmail OAuth、短信权限或 QQ 凭据。

## 5. 交接

- 计划/决策以此文档和 `AGENTS.md` 为准；模型加载相关回归先看 `core/llm/LocalLlm.kt`、`LlmState.kt`、`ui/components/ModelStatusStrip.kt`、`ui/RootViewModel.kt`、`ui/onboarding/ModelInstallGuide.kt`、`domain/chat/MathText.kt`。
- 回滚：`git checkout pre-m8-ui`（真机验收前可先保留当前提交在分支上）。
