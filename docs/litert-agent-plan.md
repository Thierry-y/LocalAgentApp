# LocalAgent 实现计划：LiteRT-LM 本地「邮件/短信摘要 + 自动回复」助理

> 状态：M0–M3 已完成；M4 Gmail 真机主要流程已跑通（登录/收件箱/回复生成），M5 邮件回复 Agent 代码完成，等待真机验证（见 `docs/m5-email-agent-plan.md` / `docs/m5-email-agent-handoff.md`）。M6 新增「多模态对话页」，代码完成、构建/单测/lint 通过，等待真机验收（见 `docs/m6-chat-plan.md` / `docs/m6-chat-handoff.md`）。M7 新增「QQ 机器人」（手机前台服务 + 官方 WebSocket + Gemma4 图片输入），代码完成、构建/单测/lint 通过；已按多轮真机反馈修复身份/多轮/后台断线/回复格式/注入测试空回复/大退停止服务，并支持自定义人设及身份兜底（默认 LocalAgent），等待复测（见 `docs/m7-qq-bot-plan.md` / `docs/m7-qq-bot-handoff.md`）。M8 新增「界面美化 / 模型手动加载 / 日间夜间主题」，代码完成、构建/单测/lint 通过，等待真机验收（见 `docs/m8-ui-model-loading-plan.md`）。
> 目标平台：Android，纯端侧推理（LiteRT-LM），不依赖云端 LLM
> 相关文档：[LiteRT-LM Overview](https://developers.google.com/edge/litert-lm/overview) · [Android Kotlin 指南](https://developers.google.com/edge/litert-lm/android) · [litert-community 模型](https://huggingface.co/litert-community)

---

## 0. 进度快照（2027-01-01，接手先看这里）

**当前状态：M0–M3 已完成；M4 Gmail 已实现，真机登录、收件箱、回复生成/指令改稿已跑通；M5 邮件回复 Agent 模式已实现并通过构建/单测/lint，等待真机验证；M6 多模态对话页代码完成、构建/单测/lint 通过，等待真机验收；M7 QQ 机器人代码完成、构建/单测/lint 通过，已按多轮真机反馈修复身份/多轮/后台断线/回复格式/注入测试空回复/大退停止服务，并支持自定义人设及身份兜底（默认 LocalAgent），等待复测；M8 界面美化、主题、模型手动加载、首次安装引导与聊天数学/表格渲染代码完成，等待真机验收。** 当前真机模型已换到 2026-12-14 版 `gemma-4-E4B-it.litertlm`，Model probe 显示工具调用 supported，`supports_function_calling: true`。M6/M7 都用同一个模型做多轮对话与图片输入，不再下载新模型。M8 不涉及新模型下载；默认上下文仍是 4096，设置页可选 2048/4096/8192（8192 未真机验证）。

| 里程碑 | 状态 | 已验收/落地 |
|---|---|---|
| M0 探针 | ✅ 完成 | LiteRT-LM 0.20.1 + Kotlin 2.4.21；K70 Pro GPU/CPU 均能出中文，benchmark 有 tok/s；Qwen3-0.6B 仅冒烟 |
| M1 短信采集 | ✅ 完成 | READ_SMS 向导、Room、首次 90 天/2000 条、进收件箱补 7 天、手动同步、含已发送；无 SMS_RECEIVED/ContentObserver；DB v1→v2 |
| M2 摘要 | ✅ 完成 | 按 thread 聚合、只摘要未闭环会话、3 会话/批、缓存、规则预筛、分类/紧急度/待回复；DB v4；已按真机反馈收尾 |
| M3 回复 | ✅ 核心闭环完成 | 三语气、可编辑、按指令改写、确认发送、SmsManager 分段 + sent 回执、send_log 闭环；DB v5；真机发送成功 |
| M4 Gmail | 🟡 真机主流程已通 | AppAuth OAuth + Keystore token / 未读同步 / MIME 解析 / 线程内回复 / 新邮件起草 + 收件人解析 + 草稿发送；DB v6；登录/收件箱/回复生成已真机验证 |
| M5 Agent | 🟡 代码完成，待真机 | 先做 Gmail 回复 Agent（只读工具/5 次调用/60 秒/ask_user/证据）；其余工具循环/批量未读/设置随后 |
| M6 对话页 | 🟡 代码完成，待真机 | DeepSeek 网页版风格本地聊天：持久 Conversation 多轮上下文、流式、图片输入、Room 历史（DB v8）、上下文裁剪、Markdown、停止/重生成；见 `docs/m6-chat-plan.md` / `docs/m6-chat-handoff.md` |
| M7 QQ 机器人 | 🟡 代码完成，待复测 | 手机前台服务 + 官方 WebSocket（无公网）+ 群 @/单聊 + 纯聊天 + 按会话限频 + Gemma4 图片输入 + 独立 QQ 页 + DB v9；已按多轮真机反馈修复身份/多轮/后台断线/回复格式/注入测试空回复/大退停止服务，并支持自定义人设及身份兜底（默认 LocalAgent）；见 `docs/m7-qq-bot-plan.md` / `docs/m7-qq-bot-handoff.md`。原 M7「打磨」顺延为 M8 |
| M8 打磨 | 🟡 代码完成，待真机 | 界面美化 + 日/夜主题 + 底部导航；模型手动加载（启动询问 / 设置页 / 各功能页状态条）+ 加载进度 + 后端/上下文设置；QQ 运行时不再自动加载；首次无模型时显示下载安装引导；设置页移除 SHA 校验与生成/工具测试；聊天 Markdown 支持表格与常见 LaTeX 数学公式；见 `docs/m8-ui-model-loading-plan.md`。兼容性/合规尚未做 |

**当前真机配置**：Redmi K70 Pro，`gemma-4-E4B-it.litertlm` 2026-12-14 版（约 3.49 GB，含最新 Gemma4 chat template 与 `supports_function_calling: true`），GPU 加载约 10 s、PSS 约 1.29 GB，`maxNumTokens=4096`。0.6B 只保留链路冒烟。

**最近完成（M8 界面/模型加载）**：
- 新增 `AppSettingsStore`：主题（跟随系统/浅色/深色）、模型后端（GPU/CPU）、上下文长度（2048/4096/8192，默认 4096）持久化；`LocalAgentTheme(themeMode)` 自定义浅/深色 scheme + 系统栏图标联动。
- 模型加载改为用户手动触发：启动询问弹窗（加载/稍后）、设置页、各功能页 `ModelStatusStrip` 一键加载；聊天/短信/邮件/QQ 的 `ensureModel` 和 QQ 服务启动都不再自动 `llm.load`。
- `LlmState.Loading` 带阶段与估算进度（按上次加载耗时平滑），各页/弹窗显示进度条；QQ 运行时只检查 `Ready`，未加载跳过并标 `MODEL_UNAVAILABLE`。
- 新增底部导航（短信/对话/邮件/QQ/设置），键盘弹出时隐藏底部导航并让输入框避让；设置页整合外观、模型文件、后端、上下文、加载释放；SHA 校验、生成测试、工具调用测试已移除。
- 首次没有模型时显示下载安装引导：打开 Hugging Face 下载页，下载后经 SAF 选文件，`importValidated` 自动复制/读元数据/选中；加载仍需用户确认。
- 聊天 Markdown 增加表格与数学片段解析：`MarkdownParser` 识别表格和 `$...$`/`$$...$$`/`\(...\)`/`\[...\]`；`MathText` 输出结构化上下标，UI 用 `BaselineShift` 渲染（避免真机字体缺 Unicode 上下标字形显示方框）；嵌套列表不再露出 `*`，带内层空格的粗体也能识别。

**最近完成（M4 Gmail）**：
- AppAuth 0.11.1 + `gmail.readonly` / `gmail.compose`；回调 scheme 由构建期 client ID 反推，token 用 Android Keystore AES-256-GCM 加密后落 SharedPreferences。
- 未读同步：`is:unread newer_than:3d` 最多 20 封，full 拉取后解析 MIME（中文 RFC 2047 主题/发件人、multipart/alternative、HTML→纯文本）入库；3 天窗口内不在未读列表的本地邮件标已读。
- Gmail 独立表 `gmail_messages` + `recipients` 收件人缓存（DB v6），不污染短信会话。
- 线程内回复：`In-Reply-To` / `References` + `threadId`，先建草稿再 `drafts.send`。
- 新邮件起草：模型只输出 `recipient_query/subject/intent/tone`，收件人由本地缓存 + 近期往来决定；多候选必须手选，发送确认卡片显示完整地址。
- 邮件正文/主题走模型 prompt，硬约束不编造日期/金额/承诺；正文 ≤300 字纯文本。
- **统一邮件版式**：模型只写正文主体，`EmailBodyFormatter` 统一拼「你好<收件人>，」+ 正文 +「此致敬礼，」+ Account 页设置的署名；模型自带/缺失的称呼和落款都会被剥掉重加。署名默认取邮箱前缀，可在 Account 页改。
- token 过期（invalid_grant）自动进入「重新登录」状态；不读系统通讯录、不申请 READ_CONTACTS。
- **待回复列表（2026-12-27）**：Gmail 列表改为「待回复」而不是「未读」；同步最近 7 天收件箱线程（最多 20 个），用线程内更晚的 SENT 邮件算 `needs_reply`（DB v7）。已读但未回的邮件保留；打开只标已读；本 App 回复发送后才把该线程清出待回复。

**下一步（建议顺序）**：
1. 真机验收 M8 界面/模型加载：按 `docs/m8-ui-model-loading-plan.md` §4.2 检查启动询问、手动加载与进度、主题切换、底部导航/键盘避让、各功能页缺模型提示、QQ 不自动加载。
2. 复测 M7 QQ 机器人修复：按 `docs/m7-qq-bot-handoff.md` 验证 LocalAgent 身份、私聊/群聊多轮、群聊不复述/@、Markdown 清洗、关闭电池优化/允许自启动后的锁屏常驻，再跑群 @/单聊/图片/限频/通知/重开恢复，并确认 QQ 侧不暴露短信/Gmail 工具。
3. 真机验证 M5 邮件回复 Agent：先跑设置页的 Test tool calling，再跑普通/复杂邮件、ask_user、取消和证据面板（见 `docs/m5-email-agent-handoff.md`）。
4. 真机验证 M6 多模态对话页：按 `docs/m6-chat-handoff.md` 逐项跑连续上下文、图片问答、停止/重生成、转屏、重启后历史、删除会话、与 Gmail/设置页互不抢占（方案见 `docs/m6-chat-plan.md` §8）。
5. M4 剩余验收项（新邮件发送、token 重登、统一版式）与 M5 其他项、M8 兼容性/合规按原计划。

**构建与验证**：
```bash
GRADLE_USER_HOME="$PWD/.gradle-home" ANDROID_USER_HOME="$PWD/.android-home" \
  ./gradlew clean :app:assembleDebug :app:lintDebug :app:testDebugUnitTest --no-daemon
```
当前这组命令通过；涉及短信/推理/UI 的改动仍需真机复测后更新本快照。

**回滚锚点**：`pre-m0` / `pre-m1` / `pre-m2` / `pre-m3` / `pre-m4` / `pre-m7` / `pre-m8-ui`；M4 从 `pre-m4` 之后开始，M7 QQ 从 `pre-m7` 之后开始，M8 UI 从 `pre-m8-ui` 之后开始，当前 HEAD 见 `git log`。

**给接手人的入口**：
- 计划与决策：本文件 §5.2（回复）、§5.3（工具层）、§5.4（Room）、§5.5（短信）、§5.6（Gmail）、§7（里程碑）、§9（决策）。
- M4 交接：§11 与 `docs/m4-gmail-handoff.md`（人工建 OAuth client、注入 client ID、真机验收）。
- M5 邮件 Agent 计划：`docs/m5-email-agent-plan.md`（待确认，未开工）。
- M8 界面/模型加载计划与交接：`docs/m8-ui-model-loading-plan.md`。
- 关键代码：`ui/inbox`、`ui/reply`、`ui/gmail`、`ui/chat`、`ui/qq`、`domain/summary`、`domain/reply`、`domain/mail`、`domain/chat`、`domain/qq`、`data/sms`、`data/gmail`、`data/chat`、`data/qq`、`service`、`core/llm`、`core/security`。
- 约束与坑：`AGENTS.md`。

---

## 1. 目标与边界

### 1.1 MVP 必须做到

1. 手机上拿到「待处理的消息」：短信通知、Gmail 邮件，以及用户手动分享进来的文本。
2. 本地模型对单条/批量消息产出**结构化摘要**：一句话摘要、要点、是否需要回复、截止时间、分类（工作/个人/营销/验证码/垃圾）。
3. 基于摘要生成**可直接发送的回复草稿**，提供 3 种语气（简短 / 正式 / 友好），用户确认后发出。
4. **主动起草新邮件**：用户说「给张伟写封邮件，说会议改到周四」，本地模型解析出收件人/主题/意图并生成正文 → 收件人解析 → 确认卡片 → 通过 Gmail API 发出（或存为草稿）。
5. 全程推理在设备上完成；无网络也能摘要和写草稿（邮件同步/发送除外）。

### 1.2 明确不做（MVP）

- 不做默认短信应用（接管短信收发，工作量和审核成本都高）。
- 不做全自动无人值守发送（合规与幻觉风险，M4 之后再评估）。
- 只支持**一个** Gmail 账号；不做附件上传、富文本/HTML 编辑、多收件人群发。
- 不做云端兜底推理。

---

## 2. 关键平台约束（决定架构，必须先认）

| 能力 | 约束 | 对策 |
|---|---|---|
| 读短信 | `READ_SMS` / `RECEIVE_SMS` 属受限权限，Play 政策只给默认短信应用或极少数例外（不上架则不适用） | **已选全量读取**：M1 用 `READ_SMS` + 首次导入 + 进收件箱按需补拉；实时入库推迟到 M5 评估。局限：每台设备要授权一次，被拒时再走「受限设置」排查（见 §5.5） |
| 发短信 | `SEND_SMS` 同样受限；直接调用 `SmsManager` 需默认短信应用 | 已授权的 `SmsManager.sendTextMessage` / `sendMultipartTextMessage`；回执用 `PendingIntent` 落本地状态 |
| 读/写邮件 | Gmail API 的 `gmail.readonly` / `gmail.compose` 是受限 scope，公开发布需 CASA 安全评估；「测试」发布状态的 refresh token **7 天过期** | 自用走 OAuth「测试」模式（接受每周重登），或换成 Workspace「内部」应用（免验证、不过期）；发信走 `gmail.compose`（可建草稿也可直接发送），不额外要 `gmail.send` |
| 自动回复 | 未确认即发送 = 产品与合规双重风险 | MVP 一律「草稿 + 一次确认」；`RemoteInput` 回复作为确认后的执行通道 |
| 后台运行 | OEM（MIUI/EMUI/ColorOS）会杀后台；Doze 限制 | 前台服务承载耗时任务 + 引导用户加白名单；批量摘要放 `WorkManager`（充电 + 息屏 + 已加载模型） |

> 结论：**「通知助理」是唯一一条既合规又低门槛的短信路径**。产品定位写成「帮你整理和回复通知里的消息」，而不是「短信管理器」。

### 2.1 个人项目（不上架 Google Play）能放宽到什么程度

重要区分：**Play 政策** 和 **Android 平台限制** 是两件事。不上架只免掉前者。

| 约束 | 不上架是否还需要处理 | 说明 |
|---|---|---|
| Play 的短信/通话记录权限政策、CASA 评估 | ❌ 不需要 | 没有审核，没有政策合规义务 |
| Android 的「受限权限」（`READ_SMS`/`SEND_SMS`/`READ_CALL_LOG`） | ✅ 仍然需要 | 系统层面自 Android 10 起只发给默认短信应用；sideload 应用要在 Android 13+ 手动开「允许受限设置」后才能授权；MIUI/ColorOS 还有二级开关 |
| 通知使用权（`BIND_NOTIFICATION_LISTENER_SERVICE`） | ✅ 需要用户手动开 | 但只是一次开关，不涉及受限权限那套流程 |
| Gmail API 的受限 scope / CASA | 视用途 | 自用 OAuth「测试」模式（≤100 测试用户）无需验证；只有数据出境到第三方服务器才触发评估，本地推理不触发 |

因此个人项目的选择其实是：

- **A. 通知级（推荐）**：一次「通知使用权」授权，能看通知里出现的短信/邮件，能通过通知的 `RemoteInput` 回复。**不需要任何受限权限**，也不用改默认短信应用。
- **B. 全量短信**：`READ_SMS`（M1 先不启用 `RECEIVE_SMS` 实时），能读历史、可靠收发。代价是需要自己维护短信会话库（否则读到的原始表结构很难用）；被拒时要做「受限设置」排查。
- **C. 无障碍读屏**：拿不到通知正文时的兜底，能读任意界面文本，但权限观感最差，不建议作为主路径。

**已定 B：全量短信**。理由：需求包含「给指定联系人写/回消息」且希望能看历史，通知级只能看到通知里出现过的片段。

M1 真机反馈后缩小了实时范围：**只读历史，按需拉取，不启用 `SMS_RECEIVED` / `ContentObserver` 后台监听**。
原因是用户不需要后台常驻，且广播时间戳与 provider `date` 可能差几秒，会让 `raw_hash` 不同而重复入库。
实时入口留到 M5（Agent 批量/通知场景）再评估。

B 的真实代价（要接受再开工）：

- 每台设备（含重装后）都要走一次受限设置向导，向导写不好就会卡死在这一步；
- 要自己维护短信会话库（`content://sms` + 按需补拉；实时监听推迟），而不是复用系统短信 App；
- 双卡选择、MMS 不支持、RCS 降级这些边界要逐个处理；
- 短信正文进本地库后，`allowBackup` 必须关掉。

**兜底方案**：如果某台设备/某个 ROM 上受限设置始终拿不到，App 内保留「退化为通知监听」的降级开关，功能降级但不至于完全不可用。这条降级路径同时是后来接微信/飞书等 IM 的入口。

**注意 A 只限制「短信的读取方式」，不限制「主动给别人写邮件」**。这两件事走的是两条独立通路：

| 需求 | 通路 | 是否受 A 影响 |
|---|---|---|
| 摘要/回复已有的短信 | 通知监听 + `RemoteInput` | 是（只能看到通知出现过的短信） |
| 给某个联系人发新短信 | `ACTION_SENDTO` 预填内容，用户点发送 | 否（但需要 B 才能静默直接发） |
| 摘要/回复已有邮件 | Gmail API `gmail.readonly` + `gmail.compose` | 否 |
| **主动给指定人写封新邮件** | Gmail API `gmail.compose`（建草稿/直接发）+ 本地联系人解析 | 否 |

### 2.2 可借鉴的实现：ccch1mneyyy/dsh-go

一个不上架、通过 GitHub 分发的高权限个人 Agent App（Flutter + Kotlin 插件 + 内置 Linux 环境）。它的取舍和我们高度相似，值得对照的四处：

| 借鉴点 | 位置 | 对我们的用法 |
|---|---|---|
| 通知监听默认关闭，用户显式开启才启用 | `app/android/.../companion/NoticeListener`（`enabled="false"` + `BIND_NOTIFICATION_LISTENER_SERVICE`） | 采集层的默认姿态：不偷偷监听 |
| 用 heads-up 通知做「允许一次 / 拒绝」确认（带 nonce 的广播） | `phone/NotificationGate.kt` | 「发送前确认」不必强制回到 App 内，通知上点一下即可 |
| 常驻能力用 `foregroundServiceType="specialUse"` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 声明 | `CompanionAlwaysOnService` | 批量摘要 / 常驻引擎的前台服务写法（API 34+ 必需） |
| 权限与能力的「探测 + 引导队列」 | `ShizukuStatus`、`MediaPermissionQueue` | 我们做「通知使用权 + 电池优化白名单 + 模型就绪」三态引导 |

不可借鉴的：它**不在端侧跑 LLM**（本机只有 VAD/ASR 的 ONNX 模型，推理由远端提供），所以 LiteRT-LM 这块仍按本文档走；另外它是 AGPL-3.0，读思路可以，直接拷代码会传染许可证。

---

## 3. 技术选型

| 项 | 选择 | 理由 |
|---|---|---|
| 推理 | `com.google.ai.edge.litertlm:litertlm-android:0.20.1` | 当前最新（2026-12-03），Kotlin 协程 API，支持 GPU/NPU、结构化输出、tool calling |
| Kotlin | **2.4.21**（必须 ≥ 2.3） | AAR 的 Kotlin metadata 是 2.4.0；实测 2.2.10 直接编译失败 |
| 构建 | 现有 AGP 9.5.3 + Gradle 9.6 + Compose BOM 2026.02.01 | 已验证可用 |
| minSdk | 24（保持） | AAR 要求 24；`RemoteInput` 直接回复也是 24+ |
| 生命周期/Compose | lifecycle 2.6.1 → **2.10.x** | 需要 `collectAsStateWithLifecycle`、`viewModel()` |
| 持久化 | Room 2.8.5 + KSP 2.3.15 | 消息/摘要/草稿的结构化查询与去重；KSP 2.3 起不再绑定 Kotlin 版本，AGP 9.5.3 下已验证可用 |
| DI | 手写容器或 Koin，**不用 Hilt** | `litertlm-android` 的 Kotlin 2.4 metadata 与旧版 Hilt 注解处理器不兼容，MVP 没必要引入 |
| 后台 | WorkManager + 前台服务 | 批量摘要、模型下载 |

### 3.1 模型档位

| 档位 | 模型 | 体积 | 适用 | 备注 |
|---|---|---|---|---|
| 轻量（M0 默认） | Qwen3-0.6B | 586 MB | 4–6 GB RAM 设备 | GPU 约 21 tok/s，中文可用，先跑通链路 |
| 均衡（M2 起默认） | Gemma3-1B-IT | 1.0 GB | 6–8 GB RAM | 摘要质量更稳，GPU 约 24 tok/s |
| 高质量 | Gemma4-E4B-IT（当前真机） / E2B | 3.5 / 2.6 GB | 8 GB+ RAM | E4B GPU 加载约 10 s，PSS 约 1.3 GB；E2B 更轻但未真机验收 |

安装后按 `ActivityManager.isLowRamDevice` + 可用存储推荐档位；允许用户在设置里手动切换并下载。

**M0 的模型获取方式**：不内置下载器。人工从 HuggingFace 下载 `.litertlm` 后，用应用内「导入」经 SAF 复制到
`filesDir/models/`（或 adb push 到同一目录），导入时读 `ModelInfo` 元数据（SHA-256 校验已按用户要求移除）。这样 M0
不引入网络权限，也避免在 Agent 会话里搬 GB 级文件；M8 增加首次安装引导，但下载仍在浏览器（Gemma 许可 + Android scoped storage），应用在用户选文件后自动安装。

**M0 实测数据**（Redmi K70 Pro，骁龙 8 Gen 3，Qwen3-0.6B，thinking 关闭，`maxNumTokens=4096`）：

| 后端 | 加载 | 首 token | Prefill | Decode |
|---|---|---|---|---|
| GPU | 3.51 s | 0.37 s | 141.4 tok/s | 17.8 tok/s |
| CPU | 0.70 s | 1.10 s | 43.4 tok/s | 11.4 tok/s |

**当前真机档位**：实际使用的是 `gemma-4-E4B-it.litertlm`（3.4 GB），不是 0.6B 冒烟档；GPU 加载约 10.1 s，进程 PSS 约 1.29 GB，`maxNumTokens` 仍为 4096。0.6B 只保留为链路冒烟。

**模型能力与换档时机**：M0 只验证可行性，Qwen3-0.6B 的回答质量不足以支撑 M2 的摘要/回复验收。
M1（短信采集 + Room + 权限向导）与模型无关，可以继续用 0.6B 做冒烟；**M2 质量验收前**把默认档位切到
Gemma3-1B-IT（1.0 GB）或 Gemma4-E4B（3.5 GB，当前真机）/ E2B（2.6 GB，更轻的备选）。当前 APK 已支持导入多个模型并在设置页切换，
换模型不需要改代码；需要写代码的是 M8 的下载/切档/删除管理。

---

## 4. 架构

```
┌──────────────────────────── Android App (:app) ────────────────────────────┐
│  Compose UI: InboxScreen / ThreadScreen / ReplySheet / SettingsScreen      │
│        │ StateFlow                                    ▲ 用户操作           │
│  ViewModel (ChatViewModel / InboxViewModel)                                 │
└────────┼──────────────────────────────────────────────┼───────────────────┘
         ▼                                              │
┌────────────────── :domain ──────────────────┐         │
│ SummarizeUseCase  DraftReplyUseCase         │◄────────┘
│ BatchSummarizeUseCase  AgentRunner(工具循环) │
│ PromptBuilder / ResponseParser(JSON 校验)    │
└────────┬───────────────────────┬────────────┘
         ▼                       ▼
┌── :core:llm ──────────┐  ┌── :data ──────────────┐
│ LocalLlm（单线程独占）│  │ Room: messages /      │
│ Engine/Conversation   │  │ summaries / drafts /  │
│ 状态机 + GPU→CPU 降级 │  │ send_log              │
│ 流式 Flow<Message>    │  │ MessageSource(接口)   │
└────────┬──────────────┘  └──────────┬────────────┘
         ▼                            ▼
   .litertlm 模型文件        NotificationListenerService
   (filesDir，导入 + 校验)    ShareReceiver / (可选)IMAP 同步
```

### 4.1 为什么所有推理集中在一个单线程执行器

`Engine.initialize()` 会阻塞数秒；`Conversation` 的流式回调、`cancelProcess()`、`close()` 都要求串行。设计成 `LocalLlm` 单例 + 单线程 `Executor` 转 `CoroutineDispatcher`，所有外部只通过 `suspend`/`Flow` 交互，避免并发关闭导致的 `IllegalStateException`。

### 4.2 模型生命周期状态机

```
NotInstalled → Downloading → Verifying(sha256+大小) → Loading → Ready(backend)
                                   │                     │
                                   └── Error(可重试) ◄────┘(GPU 失败 → 自动降级 CPU 重试一次)
Ready —(空闲 5 分钟 / 内存压力 / onTrimMemory)→ Unloading → NotInstalled? (文件保留)
```

对外暴露：

```kotlin
interface LocalLlm {
    val state: StateFlow<LlmState>            // NotInstalled/Downloading/Verifying/Loading/Ready/Error
    val info: StateFlow<ModelInfo?>           // ModelInfo: 上下文长度、支持的模态/后端
    suspend fun ensureReady(prefer: Backend)  // 幂等；GPU 失败自动回退 CPU
    fun summarize(thread: MessageThread): Flow<SummaryUpdate>
    fun draftReply(thread: MessageThread, tone: Tone, intent: ReplyIntent?): Flow<String>
    suspend fun cancel()
    suspend fun release()
}
```

---

## 5. 核心设计

### 5.1 摘要：结构化输出，不要自由文本

约束解码直接产出可解析 JSON（`ConversationConfig(enableResponseFormat = true)` + `ResponseFormat`），失败时降级为「自由文本 + 正则兜底」并标记 `parse_error`，绝不把脏文本塞进 UI。

目标 schema：

```json
{
  "summary": "物业通知：本周六上午 9-12 点停水检修，请提前储水",
  "key_points": ["12/07 周六 09:00-12:00 停水", "需提前储水"],
  "action_required": true,
  "deadline": "2026-12-07T09:00:00+01:00",
  "category": "personal",
  "urgency": "medium",
  "suggested_reply": "收到，谢谢通知，我会提前储水。"
}
```

要点：
- **按会话而不是按单条**：同一 `thread_id`（或退化为对方号码）的消息聚成一个会话；只处理「最后一条来自对方、尚未回复」的会话。用户已经回复过的会话不再生成摘要/建议回复。
- **批量摊薄成本**：一次请求打包 3 个会话（总 token 控制在 ~1800 内），返回 JSON 数组；每次点击最多处理 8 个未闭环会话。
- **长邮件线程**：先分块摘要（map），再合成（reduce）；`maxNumTokens` 用 4096–8192，随内存档位调整。
- **缓存命中**：摘要按 `thread_id` 存在 `thread_summaries`，记录生成时的 `last_message_id`；会话最后一条变化（新消息或用户回复）就视为过期，重新生成。
- **温度 0.2–0.3**，`topK=40, topP=0.95`；分类/VIP 判定可先跑规则（验证码正则、营销关键词），模型只处理灰区。

**M2 实现落点（按真机反馈调整）**：

- 摘要单位是**会话**：按 `thread_id` 聚合；没有 thread_id 时退化为对方号码。只处理最后一条来自对方、尚未回复的会话。
- 已回复的会话（最后一条是我发出的）不生成摘要，也不生成建议回复；卡上显示「已回复」。
- **M2 不生成建议回复**：0.6B 的回复草稿答非所问，回复生成留给 M3 用专门 prompt / 更强模型做；schema 去掉 `suggested_reply`，输出更短也更快。
- 约束解码：`ConversationConfig(enableResponseFormat = true)` + `ResponseFormat.json(schema)`；
  schema 是 `{"summaries":[{thread_index,summary,key_points,action_required,deadline,category,urgency}]}`。
  万一当前后端/模型不支持 LLGuidance，自动回退到普通文本模式 + 提示词要求 JSON，再由 `SummaryResponseParser` 解析。
- 批量：最多 3 个会话 / 1800 字符一批；一次点击最多处理 8 个未闭环会话，按 batch 串行。
- 规则预筛：验证码（正则提取，中英法）、强营销（「退订」+ promo）、明显垃圾短信直接生成摘要，不占模型调用。
- 分类校正：prompt 明确 work 只给工作/公司业务；快递/包裹/保险/账单/医疗/预约等生活事务归 personal。
  模型仍把这类归 work 时，`SummaryCategoryNormalizer` 用原文关键词（含法语 colis/livraison/assurance）兜底改成 personal。
  验证码/营销/垃圾强制 `action_required = false`，卡片显示「无需回复」。
- `deadline` 必须是可解析的 ISO-8601，且原文里要有日期/时间/相对时间线索，否则置空，避免小模型脑补。
- 解析失败时对批内缺失的会话单条重试一次；仍失败则计入失败数，不写脏摘要。
- 为了控制耗时：不做回复草稿、按会话合并、批量 3 个会话；20 条短信通常聚成远少于 20 个会话。

### 5.2 回复生成：约束「不编造」

System prompt 三条硬约束：

1. 用第一人称、口语化，长度 ≤ 80 字（可配置）；
2. **不得编造**日期、金额、承诺、人名；不确定的信息用 `[待确认]` 占位；
3. 只复述线程里出现过的事实；验证码/银行/营销类**不生成回复**，直接标「无需回复」。

三种语气各一套 few-shot，并按最近消息识别快递 / 工作 / 家人 / 日常场景，只注入同场景的 5 条示例；5 条覆盖不同子场景（例如快递的驿站、派送、上门取件、改期、退回），同一 prompt 内不重复子场景。示例只示范语气和句式，prompt 显式要求不照抄示例里的时间、地点、物品、称呼。另外支持用户给「意图提示」（例如「说我去不了」）。

**M3 实现落点**：

- 会话卡片上的「回复」进入回复页；语气可选 简短 / 正式 / 友好，每个语气独立缓存当前草稿（本次进程内）。
- `ReplyPromptBuilder` 用关键词给最近几条对方消息分场景（家人优先于快递/工作，避免「妈，快递到了」回成客服口吻），再按「场景 × 语气」注入 5 条子场景互不重复的 few-shot；识别不出时退回日常示例。
- `ReplyHistorySelector` 只从**同一个 thread** 里挑历史：更早的相关消息最多 3 条 + 我以前发过的回复最多 2 条；不跨会话取示例，避免把别人的人名/称呼带进来。历史里出现「张总/李经理」这类称呼、数字、验证码、金额、卡号、地址、医疗信息时，要么要求最近对话里也出现，要么直接过滤；历史示例只学语气和长度，不整段复述。
- 打开回复页时按 `thread_id` 从 provider 补拉该会话历史（最多 1000 条，按 `raw_hash` 去重），弥补初始导入只有 90 天/2000 条的限制；没有 `READ_SMS` 时静默回退到 Room 已有消息。
- 草稿是可编辑的 `OutlinedTextField`；用户输入「修改要求」后点「按这个要求修改」，模型带上下文和当前草稿重写，只返回短信正文。
- 发送前统一弹确认框，显示完整号码和正文；确认后 `SmsManager.divideMessage` + `sendMultipartTextMessage`，每段接 sent `PendingIntent`。
- `send_log` 记录 sending/sent/failed 和每段回执计数；全部段落成功才把会话视为已回复，失败会保留会话并显示错误。
- 回复页没有模型时不自动加载，由回复页顶部模型状态条提示并让用户点击「加载模型」；SEND_SMS 权限在回复页按需请求。
- 回复页的「已发送」按 `send_log.sentAt` 与当前最新 inbound 比较；同一会话来了新消息后，旧 sent 不再锁住草稿，会自动清空旧草稿并允许重新生成。
- 「重新生成」会带上一版草稿并换随机 seed；模型原样返回时自动用更高温度重试一次，仍相同则提示用户换说法/补要求，不再静默返回旧文本。
- 「按这个要求修改」要求必须体现修改指令、不能原样返回当前草稿；同样有随机 seed + 一次重试。
- 简短语气单独约束：只回确认词或 2–10 字短答（好的/收到/没问题/去不了），不复述原文；`ShortReplyGuard` 用长度 + 原文 6 字连续片段检测复读，命中后重试一次，仍复读则提示用户改语气或手动编辑。
- M3 草稿暂存在 ReplyViewModel 内存（转屏保留，进程死亡丢失）；发送后的正文写 `send_log`。草稿历史表留到后续需要时再加。

### 5.3 Agent 工具层（M4 预留，M5 实施中）

> **2026-12-17 变更：先做 Gmail 回复 Agent 子项**，详细计划见 [`docs/m5-email-agent-plan.md`](m5-email-agent-plan.md)。
> 与下面旧草案的差异：v1 仅 Gmail、只读、无发送/写工具；原生工具调用改用
> `automaticToolCalling = false` 手动循环；上限 5 次工具调用/60 秒活跃时间；新增 `ask_user` 中途补信息与证据面板。
> 下面的 M5 通用工具表保留作后续参考，不直接按它实施。

用 LiteRT-LM 的 `@Tool` + `ToolSet` 反射注册（`automaticToolCalling = true`），工具全部在本地执行：

| 工具 | 作用 | 副作用 |
|---|---|---|
| `list_unread(limit)` | 拉未读摘要列表（短信 + 邮件） | 只读 |
| `get_thread(id)` | 取线程原文 | 只读 |
| `draft_reply(thread_id, tone, intent)` | 生成草稿 | 只写本地 DB |
| `send_reply(thread_id, text)` | 发送（短信走 `SmsManager`，邮件走 Gmail） | **必须带确认令牌**，二次确认后才放行 |
| `resolve_recipient(name)` | 把「张伟」解析成邮箱/号码 | 只读（近期通信人 + 本地缓存） |
| `compose_email(to, subject, body, thread_id?)` | 建草稿（可指定线程内回复） | 写 Gmail 草稿 |
| `send_email(draft_id)` | 发送草稿 | 外部副作用，必须确认 |
| `mark_handled(thread_id)` | 标记已处理 | 本地 |

循环上限 4 轮工具调用，超限回退为「直接回答」。自动发送默认关闭，作为设置项且默认需要每次确认。

**M4 只做能力层，不接 ToolSet**：OAuth / 同步 / MIME / 回复 / 起草 / 发送已经拆成
`GmailRepository`、`ComposeEmailUseCase`、`RecipientRepository` 等可直接包装的 use case；
真正的工具循环、确认令牌和批量未读留到 M5。

### 5.4 数据模型（Room）

```sql
messages(id TEXT PK, source TEXT, thread_id TEXT, sender TEXT, body TEXT,
         received_at INTEGER, raw_hash TEXT UNIQUE, handled INTEGER)
thread_summaries(thread_id TEXT PK, summary TEXT, key_points TEXT, action_required INTEGER,
                 deadline INTEGER, category TEXT, urgency TEXT, model TEXT, created_at INTEGER,
                 last_message_id TEXT, last_message_at INTEGER)
send_log(id INTEGER PK AUTOINCREMENT, thread_id TEXT, address TEXT, body TEXT,
         sent_at INTEGER, status TEXT, error TEXT, draft_hash TEXT,
         parts_total INTEGER, parts_ok INTEGER, parts_failed INTEGER)
-- drafts 表暂缓：M3 草稿在 ReplyViewModel 内存；发送后正文在 send_log 里
```

M1 实现额外加了 `type`（provider 的收件箱/已发送类型）、`read`（未读标记）、`external_id`（provider `_id`）
三列；`raw_hash = sha256(address + "\0" + body + "\0" + date)` 唯一索引去重，`id = "sms:" + raw_hash`。

DB v2 迁移只清数据不改表结构：删除有 provider 对应行的旧广播副本，以及同一 `external_id` 的重复行，
用于修复 v1 实时监听时期已经产生的双入库。DB v4 用 `thread_summaries` 替代按消息的 `summaries`：
主键是 `thread_id`，`last_message_id` 用于判断缓存是否过期；旧表在迁移中删除。

### 5.5 短信采集：全量 `READ_SMS`（已定）

**Manifest**

M1 声明/请求 `READ_SMS`；M3 已加 `SEND_SMS` 并在回复页按需请求；`RECEIVE_SMS` 随实时监听一起推迟。

```xml
<uses-permission android:name="android.permission.READ_SMS"/>
<uses-feature android:name="android.hardware.telephony" android:required="false"/>
<uses-permission android:name="android.permission.SEND_SMS"/>
<!-- 已加 SEND_SMS；需要双卡切换时再补 READ_PHONE_STATE，MVP 用系统默认订阅 -->
```

**权限引导（每台设备一次性，必须做成可诊断的向导，而不是一句「权限未授予」）**

1. 先直接 `requestPermissions(READ_SMS)`。K70 Pro 实测不需要先开「允许受限设置」，系统弹窗会直接出现。
2. 如果请求被拒或一直读不到，再把「应用信息 → 右上角 ⋮ → 允许受限设置」作为**排查项**显示，而不是强制第一步。
3. 国产 ROM 二级开关：MIUI「权限管理 → 短信」、ColorOS「权限 → 短信」、部分机型在「特殊权限」里另有开关。
4. 每一步都用 `checkSelfPermission` 实测，失败时告诉用户「卡在哪一步、点哪里」，并提供一键跳转 `ACTION_APPLICATION_DETAILS_SETTINGS`。
5. 重装、换机、部分 ROM 的系统更新后需要重做；App 内要能随时重新进入这个向导。

**读取**

- 首次全量导入：`contentResolver.query(Telephony.Sms.CONTENT_URI)` 按 `date` 倒序，**限制最近 90 天 / 2000 条**，避免一次拉爆内存；M1 先在 InboxViewModel 的前台协程里导入，可取消。前台服务推迟到 M2/M5 的批量/后台任务，避免 M1 为了几十秒的导入额外引入通知与 FGS 权限。
- 实时：M1 **不做**。进入收件箱时静默补拉最近 7 天，另有手动「同步」按钮；不再注册 `SMS_RECEIVED` / `ContentObserver`，避免后台常驻和双入库。
- 已发送：同一个 provider 查询默认包含 `type=2`（已发送）；若 OEM provider 的 `content://sms` 不返回已发送，再单独查 `content://sms/sent` 兜底。RCS/富媒体消息不在 SMS provider 里，读不到。
- 去重迁移：DB v1 → v2 会删除「有 provider 对应行的广播副本」以及同一 `external_id` 的重复行，修复旧版本已产生的双入库。
- 去重：`raw_hash = sha256(address + body + date)`，`_id` 作为外部键。
- 会话聚合：直接用 provider 的 `thread_id`，不要按号码自己拼。
- RCS/富文本在 provider 里可能只剩占位文本 → 标记 `unsupported`，只展示不推理。

**发送**

- `SmsManager` + `divideMessage`/`sendMultipartTextMessage` 处理超长（>70 汉字的 UCS-2 分片）。
- 回执用 `PendingIntent` 落本地状态 `sending → sent / failed`，把 `RESULT_ERROR_NO_SERVICE` 等映射成人话。
- 双卡：MVP 用系统默认订阅并在 UI 标注；M8 再做卡选择（需 `READ_PHONE_STATE`）。
- 不做 MMS，检测到 MMS 线程只读不回复。

**隐私**

- 短信正文只进本地 Room，**不进日志、不进任何上报**。
- manifest 的 `allowBackup` 改为 `false`（现在项目里是 `true`），否则短信库会进云备份。
- 设置页提供「一键清空本地消息库」。

> 通知监听在 B 方案下**不再是必需**：短信走 provider 更全更准。保留给后续接第三方 IM（微信/飞书）时用，属 P2。

### 5.6 Gmail 接入（读 + 写，含主动发信）

**Scope 只要两个**：`gmail.readonly` + `gmail.compose`。后者既能建草稿也能发送草稿，不必额外申请 `gmail.send`，减少一个受限 scope 的暴露面。

**认证**：AppAuth-Android 或 Google Identity 的 `AuthorizationClient`；OAuth 客户端类型选 Android（包名 + SHA-1），自定义 scheme 回跳。token 存 Keystore 加密的 `EncryptedSharedPreferences`，并记录 scope 与过期时间。

**读取**：
- 列表：`users.messages.list(q = "is:unread newer_than:3d", maxResults = 20)`
- 正文：`users.messages.get(format = "full")` → 解析 MIME multipart → HTML 用轻量转换器/NanoHTTPD 级别的解析降级为纯文本，保留链接文字
- 增量：记住 `historyId`，下次用 `users.history.list` 只拉变化，避免全量翻页
- 配额：`messages.get` 约 5 units/次，项目默认 1M units/天，个人使用远够

**写**：
- 在已有线程里回复：`messages.send` 带 `threadId`，并设置 `In-Reply-To` / `References` 头，否则客户端会把回复拆成新会话
- 新邮件：`drafts.create`（先落草稿，UI 可再编辑）→ 用户确认 → `drafts.send`；确认卡片必须显示**完整邮箱地址**，不是只显示昵称
- 正文用 `text/plain; charset=utf-8`，不生成 HTML（小模型产出 HTML 风险高）

**已知坑（个人项目必读）**：
- OAuth 发布状态为「测试」时，**refresh token 7 天过期**，用户每周要重登一次。三个选项：接受它（M0–M3 阶段够用）／换成 Workspace「内部」应用（免验证、不过期）／改用 IMAP + 应用专用密码。
- `gmail.readonly`、`gmail.compose` 都是受限 scope，公开分发需 CASA；自用测试模式不触发，因为数据不出设备（只到 Google API）。

**M4 实现落点（2026-12-10，代码完成待真机）**：

- 依赖 `net.openid:appauth:0.11.1`。Android OAuth client 的 redirect 是
  `com.googleusercontent.apps.<client-id>:/oauth2redirect`；scheme 由构建期 `gmail.clientId`
  反推，通过 `appAuthRedirectScheme` 占位符合并进 AppAuth 的 `RedirectUriReceiverActivity`。
  client ID 不是密钥，但绑定包名 + 签名 SHA-1，放 `local.properties` 或环境变量，不进仓库。
- token：AppAuth 的 `AuthState` JSON 用 Android Keystore AES-256-GCM 加密后落
  SharedPreferences（`GmailCredentialStore`；不用已停止维护的 EncryptedSharedPreferences），
  账号邮箱 / historyId / 上次同步时间也一起加密。
- 刷新：`performActionWithFreshTokens`。`invalid_grant`（测试模式 7 天到期）清本地 token
  并进入 `NeedsReauth`，UI 显示「重新登录」；网络错误只提示，不清 token。
- 同步：M4 用 `is:unread newer_than:3d` 重查 + 20 条封顶，新消息拉 full；3 天窗口内
  本地未读但不在列表里的标已读。historyId 已落盘，但暂不做 `history.list` 增量（见 §9）。
- MIME：Gmail 用独立表 `gmail_messages`，不与短信会话混存；解析 RFC 2047 主题/发件人、
  multipart/alternative 优先 `text/plain`、HTML 降级纯文本、无正文回退 `snippet`；
  附件不下载，正文截断 20k 字符。
- 回复：`drafts.create`（带 `threadId` + `In-Reply-To` + `References`）再 `drafts.send`。
  回复和新邮件统一走草稿，中途失败可在 Gmail 草稿箱找回。
- 新邮件：两段式。`ComposeEmailUseCase.plan()` 用约束解码输出
  `recipient_query/subject/intent/tone`（失败回退普通 JSON + `EmailPlanParser`）；
  `RecipientRepository` 只在本地 `recipients` 缓存 + 近 90 天 Gmail 发件人里匹配，
  不读通讯录、不做拼音索引；零候选要求手输，多候选必须点选，选中后才写正文。
- UI：`ui/gmail` 三个 tab（未读 / 写邮件 / 账号）+ 邮件详情内回复；发送确认框显示
  完整地址、主题和正文。账号页显示 client ID / redirect、邮件署名设置、7 天 token 提示和隐私说明。
- **版式统一**：prompt 明确要求模型不写称呼/落款；`EmailBodyFormatter` 再兜底剥掉模型
  自带的「你好…」「此致/敬礼」「Best regards」等，按固定模板重加「你好<收件人>，/ 正文 /
  此致敬礼，/ 署名」。回复用原邮件发件人名，新邮件用选中的收件人名；名字缺失或本身是邮箱时
  退回「你好，」。
- **待回复（2026-12-27 追加）**：列表从 `unread` 改成 `needs_reply`。收件箱同步改为
  `in:inbox newer_than:7d`，对每个去重后的线程调用 `threads.get`（含 SENT），由
  `GmailReplyState` 计算每条来信后面是否有 SENT 邮件；最多 20 个线程。打开邮件仍走
  `markRead`，但不改 `needs_reply`；本 App 发送回复后调用 `markThreadReplied` 清掉该线程；
  Gmail 里外部回复过的邮件会在下次同步/Agent 拉线程时被纠正。已知限制：只主动同步最近 7 天/20 个线程，
  更早的邮件若之前已缓存会保留，否则需要 Agent 搜索或后续分页。
- M4 不注册 §5.3 的 ToolSet：Agent 工具循环留到 M5；`ComposeEmailUseCase` /
  `GmailRepository` / `RecipientRepository` 已按「可直接包成 `@Tool`」的粒度拆开。
- 未做/已知限制：不做 history 增量；不读通讯录/拼音；不发 HTML；不做附件与多人收件；
  草稿不落本地表（只在 Gmail 侧）；未读查询封顶 20 条。

### 5.7 收件人解析：把「张伟」变成邮箱

这是「给具体某个人写邮件」最容易翻车的地方，**模型不参与映射**，只负责输出原始查询串：

```json
{"recipient_query": "张伟", "subject": "会议改期", "intent": "把周四的评审改到周五上午", "tone": "formal"}
```

解析顺序（命中即停，全部本地，**不申请 `READ_CONTACTS`**）：

1. **本地收件人缓存**：之前手输过、或发过信的地址（`recipients(name, address, last_used_at, source)` 表），带拼音/首字母索引；
2. **近期通信人**：Gmail 近 90 天往来地址 + 短信收发号码，从本地已同步数据里扫，不额外调 API。

因为不读通讯录，**第一次给某个从未往来过的人发邮件必然解析不出来**——这是这个选择的固有代价，用两步兜住：

- 零候选时确认卡片直接给「输入邮箱」入口，输完存进 `recipients` 表（`source = manual`），下次就命中了；
- 输入时给「最近用过」的补全列表，避免每次重打。

多候选 → 列出来让用户点；**绝不猜**：发错人的代价远高于多问一句。发送卡片上必须显示完整地址，而不是只显示名字。

---

## 6. 性能与内存预算

| 指标 | 目标 | 手段 |
|---|---|---|
| 冷启动加载（1B，cacheDir 命中） | ≤ 6 s | 启动即后台 warmup，`cacheDir` |
| 首 token（已加载，GPU） | ≤ 1 s | 预置 system prompt（`prefillPrefaceOnInit`） |
| 单条短信摘要 | ≤ 2.5 s GPU / ≤ 6 s CPU | 批量 + 结构化输出 |
| 生成回复 / 邮件正文 | ≤ 4 s（≤80 字）/ ≤ 8 s（≤300 字） | `maxOutputToken = 256` / `512` |
| 常驻内存 | 0.6B ≈ 0.8 GB / 1B ≈ 1.3 GB | 空闲卸载；`onTrimMemory` 释放 |
| 批量 20 条未读 | ≤ 25 s，前台任务可取消 | WorkManager + 充电/息屏约束 |

温度/电量：连续推理 > 60 s 时降速提示；`ThermalStatus` 过热时暂停批量任务。

---

## 7. 里程碑

| 阶段 | 内容 | 验收标准 | 估时 |
|---|---|---|---|
| **M0 探针（已完成）** | 升 Kotlin 2.4.21、加依赖/manifest、模型导入与元数据检查、`Engine` 加载、一条流式输出 | 真机（一台 GPU、一台 CPU-only）能输出中文且 `BenchmarkInfo` 有 tokens/s | 0.5–1 d |
| **M1 采集（已完成）** | `READ_SMS` 权限向导（请求为主，受限设置/ROM 开关做排查）+ 首次导入 + 按需补拉 + 已发送/收件箱列表 + Room | 真机拿到历史短信（含已发送）；手动同步能拉到新短信；拒绝时向导能指到具体一步 | 3–4 d |
| **M2 摘要（已完成）** | 按会话聚合、只摘要未闭环会话、批量、缓存、规则预筛、Inbox 会话卡片（分类/紧急度/待回复） | 20 条真实样本 summary 可读率 ≥ 90%，JSON 解析失败率 < 5% | 2 d |
| **M3 短信回复（已完成；prompt 重构待体验复测）** | 三种语气草稿、用户编辑、让模型按需求修改、确认发送、`SmsManager` 分段发送 + sent 回执、`send_log` 闭环 | 能对短信完成一次「生成→改→发」闭环，失败有明确原因 | 2–3 d |
| **M4 Gmail（代码完成，待真机）** | OAuth 登录与令牌管理、未读同步与 MIME 解析、回复、**新邮件起草 + 收件人解析 + 发送** | 说「给张伟写封邮件说周四会议改周五」能走完 候选确认→草稿→发送；token 过期能自动引导重登 | 3–4 d |
| **M5 Agent（先做邮件回复 Agent）** | Gmail 回复 Agent：只读搜索/线程工具、5 次工具调用/60 秒、`ask_user`、证据来源；之后再做工具循环、批量未读、设置页 | 复杂邮件能自主查历史并生成带证据的回复；简单邮件仍走普通生成 | 邮件 Agent 约 5–8 d，其余另估 |
| **M6 多模态对话** | DeepSeek 网页版风格本地聊天：持久 Conversation 多轮上下文、流式、停止/重生成、图片输入（视觉模型校验与降级）、Room 会话/消息、上下文裁剪、Markdown、会话列表 | 连续追问能引用上一轮；图片问答正确；离开再回/杀进程后历史还在；4096 上下文不溢出；与 Gmail/探针互不抢占 | 2–3 d |
| **M7 QQ 机器人（代码完成，待真机）** | 手机前台服务 + 官方 WebSocket（无公网）+ 群 @/单聊 + 纯聊天（不接短信/Gmail 工具）+ 按会话限频 + Gemma4 图片输入 + 独立 QQ 页 + 独立 Room 表（DB v9） | 群里 @ 文字/图片能回复；开关/通知/锁屏常驻正常；同一会话每分钟超限被丢弃；QQ 侧不能访问设备数据 | 2–3 d |
| **M8 打磨** | 模型管理（多档下载/切换/删除）、GPU 兼容名单与降级、性能与电量、隐私说明、上架合规 | 4 款不同 SoC 真机不崩；APK + 模型流程可交付 | 3 d |

MVP = M0–M4（约 11–14 个工作日）；完整 Agent ≈ 19 个工作日。

---

## 8. 风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| 受限权限拿不到（ROM 差异 / 重装 / 系统更新） | 采集层整体失效 | 可诊断向导 + 一键跳转 + 逐机验证；保留「退化为通知监听」开关；真机矩阵至少覆盖 MIUI/ColorOS/原生 |
| 短信正文进备份/日志 | 隐私事故 | `allowBackup=false`；日志白名单；异常上报脱敏；一键清空 |
| OEM 杀后台导致采集不到 | 功能不可用 | 引导加白名单 + 前台服务；首页显示「监听状态」 |
| 小模型幻觉（编造截止时间/承诺） | 用户信任崩塌 | 结构化 schema + 事实约束 + 强制人工确认；`deadline` 必须能在原文中找到时间字符串，否则置空 |
| GPU 兼容性（部分 Mali/Adreno 无 OpenCL） | 首次回复报错 | 捕获后自动降级 CPU 并在设置里记住该设备 |
| 模型文件损坏/空间不足 | 启动失败 | 导入时读 `ModelInfo` 元数据（不再算 SHA-256）；导入前检查剩余空间 ≥ 2× 模型体积 |
| 长上下文超限 | 摘要截断 | map-reduce + 线程裁剪（保留最近 20 条 + 摘要） |
| Gmail 受限 scope 的「测试」模式 7 天令牌过期 | 用户每周重登 | 引导 UI 明示；或迁 Workspace 内部应用；或 IMAP 兜底 |
| 收件人解析错误 → 发错人 | 无法挽回 | 不读通讯录，只用本地缓存 + 近期通信人；多候选必须确认；卡片显示完整地址；发送前 3 s 倒计时可取消 |
| MIME/HTML 邮件解析失败 | 摘要为空 | 保留 `snippet` 兜底；解析失败标记 `needs_review` 不生成回复 |
| 小模型写长邮件质量不足 | 用户体验差 | 限制在 300 字以内 + 要点式结构；提供「扩写」二次生成 |

---

## 9. 决策记录

已定：

- **邮件 = Gmail API**（`gmail.readonly` + `gmail.compose`），因为需求包含「给指定的人写封新邮件」，通知级方案无法满足。
- **短信 = 全量 `READ_SMS` + `SEND_SMS`**，因为需要读历史、给指定联系人发消息；接受每台设备的受限权限引导与自建短信库。
- **收件人解析 = 本地缓存 + 近期通信人**，不申请 `READ_CONTACTS`；首次给陌生人发信走手输并记住。
- **推理全部端侧**，Gmail 只是数据与投递通道。
- **模型档位**：M0 用 Qwen3-0.6B 验证链路；当前真机使用 Gemma4-E4B-IT（3.5 GB），
  E2B（2.6 GB）作为更轻的备选，0.6B 保留为冒烟测试档。换模型是数据/配置层面的动作，不需要改推理代码。
- **短信同步方式**：M1 按需拉取（进收件箱补 7 天 + 手动同步），不做 `SMS_RECEIVED` / `ContentObserver` 后台监听；
  实时入口推迟到 M5 重新评估。M1 只请求 `READ_SMS`，`SEND_SMS` 到 M3 再加。
- **摘要单位**：M2 按会话（thread）而不是按单条消息；只处理最后一条来自对方、尚未回复的会话。
- **建议回复**：M2 不生成，避免低阶模型答非所问；M3 用专门 prompt 和更强模型做草稿。
- **发送闭环**：以 `send_log.status = sent` 作为「我已回复」的真相；即使系统短信 App 没把发出的短信写回 provider，会话也不会重新变成待回复。
- **草稿持久化**：M3 先放内存，不建 drafts 表；后续需要草稿历史再迁移。
- **Gmail 存储**：M4 用独立的 `gmail_messages` / `recipients` 表（DB v6），不复用短信 `messages` 表；
  两边的 thread/address 语义不同，混存会污染 `ThreadGrouper` 和短信回复页。统一收件箱留到 M5。
- **Gmail 增量同步**：M4 先每次重查 `is:unread`（20 条封顶）而不是 `history.list`；个人邮箱配额足够，
  也能避免漏处理 label 事件。`historyId` 已落盘，M5 需要时再切增量。
- **Gmail OAuth client ID 构建期注入**：Android client 绑定包名 + SHA-1，redirect scheme 必须静态声明，
  所以 client ID 从 `local.properties` / 环境变量进 BuildConfig + manifest 占位符；改完重装 APK。
- **收件人解析**：M4 只做「本地 recipients 缓存 + 近 90 天 Gmail 发件人」的 contains 匹配，
  不做拼音/首字母索引，也不申请 `READ_CONTACTS`；零候选手输、多候选必选。
- **发送路径**：回复和新邮件都先 `drafts.create` 再 `drafts.send`，确认卡片与发出内容一致，
  失败还能在 Gmail 草稿箱找回；不做自动发送。
- **M4/M5 边界**：M4 只做 UI 能力和 use case，不注册 LiteRT-LM `ToolSet`；工具循环、确认令牌、
  批量未读、设置页归 M5。
- **M5 邮件回复 Agent（2026-12-17）**：只做 Gmail 回复，邮件/短信工具分离；v1 只读工具、无发送；
  使用原生工具调用但 `automaticToolCalling=false` 自己控制循环；上限 5 次工具调用/60 秒活跃时间
  （等待 `ask_user` 不计时）；提供 `ask_user` 中途补信息；证据只在 UI 展示，不写进正文；
  用户按邮件手动选择普通/Agent 模式。详见 `docs/m5-email-agent-plan.md`。

待定：

1. **Gmail OAuth 发布状态**：A) 测试模式（7 天令牌过期，够开发期用） / B) 迁 Workspace「内部」应用（不过期，需 Workspace 账号） / C) 暂时接受手动重登
2. **回复/发信强度**：A) 一律草稿 + 确认（推荐） / B) 白名单联系人免确认 / C) 全自动（M8 之后再评估）

---

## 10. 附：0.20.1 实测要点（已在本机验证）

- 依赖：`com.google.ai.edge.litertlm:litertlm-android:0.20.1`，AAR 自带 `arm64-v8a` / `x86_64` 的 `liblitertlm_jni.so`（约 22 MB）。
- **Kotlin 2.2.10 无法编译**：`metadata version is 2.4.0, but the compiler version 2.2.0 can read versions up to 2.3.0`；升到 2.4.21 后 `:app:compileDebugKotlin` 通过。
- 已编译验证的 API 形态：
  - `Engine(EngineConfig(modelPath, backend, cacheDir, maxNumTokens))` + `initialize()`
  - `engine.createConversation(ConversationConfig(systemInstruction, tools, automaticToolCalling, maxOutputToken, samplerConfig))`
  - `conversation.sendMessageAsync(text): Flow<Message>`、`cancelProcess()`、`getTokenCount()`、`close()`
  - 工具：`class X : ToolSet` + `@Tool(description = "...")` + `tools = listOf(tool(X()))`
- GPU 需 manifest 内声明 `libvndksupport.so`、`libOpenCL.so`（`required="false"`），否则报 `Can not find OpenCL library on this device`。
- 模型文件不要放 `assets/`；用 `filesDir` + 导入/`adb push`。
- 0.20.1 的 AAR 只带 `arm64-v8a` / `x86_64` 的 `liblitertlm_jni.so`；不加 `abiFilters` 会产出
  32 位 APK，能安装但加载模型时必然找不到 native 库。
- `Conversation.getBenchmarkInfo()` 标了 `@ExperimentalApi`，需要 `@OptIn`；`getTokenCount()` 和
  `ModelInfo.maxContextTokens()` 是函数，不是 Kotlin 属性，别按属性写。
- 结构化输出必须给 `ConversationConfig.enableResponseFormat = true`，否则 `sendMessage(..., responseFormat=...)`
  会直接抛 `response_format cannot be used unless enableResponseFormat=True`。`ResponseFormat.json(Map)` 会先校验
  JSON schema 字符串；LLGuidance 初始化失败时要有普通文本 JSON 兜底。
- 只 opt-in 不够：必须在 **Engine 初始化前** 设置 `ExperimentalFlags.enableBenchmark = true`，
  否则 `getBenchmarkInfo()` 会抛 `Benchmark is not enabled. Please make sure the BenchmarkParams is set
  in the EngineSettings.`，UI 上就不会出现 tokens/s。
- `litert` 依赖的 manifest 会带 `FOREGROUND_SERVICE` / `WAKE_LOCK` / `ACCESS_NETWORK_STATE` /
  `RECEIVE_BOOT_COMPLETED`（为 AiPack 下载模型准备）。M0 用 `tools:node="remove"` 移除了，
  将来做下载时再按需加回。

---

## 11. M4 Gmail 交接（人工操作）

详细步骤、命令和失败排查见 [`docs/m4-gmail-handoff.md`](m4-gmail-handoff.md)。摘要：

1. 在 Google Cloud 建项目 → 启用 Gmail API → OAuth consent screen 选 External / Testing，
   把测试账号加进 Test users。
2. 建 OAuth client（Android）：package `com.yty.localagent`，SHA-1 用构建 APK 的 debug keystore。
   当前仓库构建约定用 `.android-home/debug.keystore`（SHA-1 见交接文档）；若改用 Android Studio
   的 `~/.android/debug.keystore`，SHA-1 不同，需要另建 client 或统一构建环境。
3. 把 client ID 写进 `local.properties`：`gmail.clientId=<id>.apps.googleusercontent.com`，
   重新 `assembleDebug` 并安装（manifest 的 redirect scheme 会随构建更新）。
4. 真机验收：登录 → 同步未读 → 打开中文邮件 → 回复自己 → 用一句话起草新邮件 → 确认发送 →
   在 Gmail 侧确认线程/正文；最后在 Google 账号里撤销授权，验证 App 会引导重新登录。

**M4 不需要下载新模型**：现有 `gemma-4-E4B-it.litertlm` 足够；模型下载/切换属于 M8。
