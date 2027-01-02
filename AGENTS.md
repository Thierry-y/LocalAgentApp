# AGENTS.md — 本仓库的工作约定（给编码 Agent）

**项目**：LocalAgent — Android 端侧 AI 助理。用 LiteRT-LM 在手机上跑本地 LLM，做短信/Gmail 的摘要、回复、「给指定的人写封邮件」、本地多模态对话和 QQ 群 @/单聊机器人。
**包名**：`com.yty.localagent` · **计划书**：[docs/litert-agent-plan.md](docs/litert-agent-plan.md)（方向变更先改计划书，再改代码）
**当前进度**：M0–M3 已完成；M4 Gmail 真机主要流程已跑通（登录/收件箱/回复生成），M5 邮件回复 Agent 代码完成并已做防提示注入加固、构建/单测/lint 通过，等待真机验证（计划 `docs/m5-email-agent-plan.md`，交接 `docs/m5-email-agent-handoff.md`）；M6 多模态对话页代码完成、构建/单测/lint 通过，等待真机验收（计划 `docs/m6-chat-plan.md`，交接 `docs/m6-chat-handoff.md`）；M7 QQ 机器人已完成多轮真机反馈修复（身份、多轮、后台断线、群聊复述/自称/Markdown 回复、注入/改身份测试空回复、大退停止服务、自定义人设及其身份兜底；用户真机确认人设 Prompt 能进入角色），默认人设 `LocalAgent`，QQ 页可自定义人设 Prompt，身份问句识别覆盖常见变体，人设保存同步落盘并显示保存状态，构建/单测/lint 通过，等待整体验收（计划 `docs/m7-qq-bot-plan.md`，交接 `docs/m7-qq-bot-handoff.md`；原 M7「模型管理/打磨」顺延为 M8）。M8「界面美化 / 模型手动加载 / 日间夜间主题」代码完成，构建/单测/lint 通过，等待真机验收：自定义浅/深主题与跟随系统切换、底部导航、设置页（模型选择/后端/上下文长度/加载进度）、启动询问是否加载、各功能页模型状态条一键加载；模型不再在任何功能入口或 QQ 服务启动时自动加载；设置页已移除 SHA 校验/生成测试/工具调用测试；首次没有模型时显示下载安装引导（浏览器下载 → 选文件后自动复制、读元数据、选中）；聊天 Markdown 支持表格与常见 LaTeX 数学公式（`MathText` 解析为结构化片段，上下标用 Compose BaselineShift 渲染，避免设备缺字形）。计划/交接见 `docs/m8-ui-model-loading-plan.md`。接手先看计划书 §0、`docs/m4-gmail-handoff.md`、`docs/m5-email-agent-plan.md`、`docs/m5-email-agent-handoff.md`、`docs/m6-chat-handoff.md`、`docs/m7-qq-bot-plan.md`、`docs/m7-qq-bot-handoff.md` 和 `docs/m8-ui-model-loading-plan.md`。

---

## 1. 分工：什么交给人，什么自己做

判断标准：**需要人的设备、账号、网络出口或眼睛的，一律交接，不要硬做。**

### 必须交给人类（不要自己尝试）

| 事项 | 原因 |
|---|---|
| 下载 `.litertlm` 模型（0.6–3.5 GB） | 大文件、HuggingFace 可能要登录/接受 Gemma license，且不该占用 Agent 会话的带宽与磁盘 |
| 创建 Google Cloud 项目 / 启用 Gmail API / 创建 Android OAuth client | 需要账号与同意屏，包名 + SHA-1 绑定只能人工操作 |
| 真机授权与测试 | 「允许受限设置」、运行时权限弹窗、通知使用权、电池优化白名单、OAuth 同意屏、点确认按钮 |
| OAuth 重登 | 测试模式下 refresh token 7 天过期，只有人能重新授权 |
| QQ 开放平台配置与 AppSecret 录入 | 需要账号登录、群主授权、真机输入 secret；Agent 不应索要或写入仓库 |
| 花钱 / 申请配额 / 签名 / 上架 | 涉及账号与费用 |
| 破坏性操作 | 卸载重装（丢本地库）、清 app data、删模型文件——先问再动 |
| 验收类判断 | 「屏幕上长什么样」「这条短信摘要读起来对不对」 |

### 可以自己做

- 写/改代码、改 Gradle、写单测、`./gradlew :app:assembleDebug`、静态检查
- 读官方文档、核对 AAR 里的真实 API、写/改计划书
- 仓库内的脚本与临时验证（注意 §5 的沙箱限制）

### 边界情况

- 需要连续对话式验证（「发一条短信看它回什么」）→ 交给人类跑一轮，拿回日志再改。
- 不确定某 API 在当前版本是否存在 → 用 §9 的 `javap` 方法自己查，不要猜，也不要靠记忆写代码。

---

## 2. 交接卡片：每次请人做事都用这个格式

不要只说「请你跑一下」。按六段写：

```
### 交接：<一句话标题>

1. 为什么需要你：<一句话>
2. 你要做的事：
   1) <步骤，可直接复制的命令>
   2) ...
3. 怎么算成功：<期望输出/文件大小/界面现象>
4. 失败怎么办：<常见错误 → 处理方式>
5. 需要回报：<贴哪段日志、截什么图、说哪个现象>
6. 我这边不动：<你在操作期间我不会改哪些文件，避免冲突>
```

**示例**

```
### 交接：下载并推送 Qwen3-0.6B 模型

1. 为什么需要你：586 MB 模型文件在 HuggingFace，可能要求登录；Agent 不下载大文件。
2. 你要做：
   1) 打开 https://huggingface.co/litert-community/Qwen3-0.6B
   2) 下载 Qwen3-0.6B.litertlm 到 ~/Downloads/
   3) 确认大小约 586 MB
   4) adb push ~/Downloads/Qwen3-0.6B.litertlm /data/local/tmp/
   5) adb shell run-as com.yty.localagent cp /data/local/tmp/Qwen3-0.6B.litertlm files/
3. 怎么算成功：`adb shell run-as com.yty.localagent ls -l files/` 显示文件且大小一致。
4. 失败怎么办：403/需要登录 → 在页面接受 license 后用带 token 的下载；`run-as` 报错 → 确认装的是 debug 包。
5. 需要回报：文件大小 + 第 5 步的输出。
6. 我这边不动：app/src/main 下的文件。
```

---

## 3. 硬约束（违反会直接编译或运行失败）

- **Kotlin 必须 2.4.x**（M0 已升到 2.4.21）。`litertlm-android` 的 Kotlin metadata 是 2.4.0，2.2 编译器直接报 incompatible。AGP 9.5 的内置 Kotlin 默认 KGP 是 2.2.10，靠 compose 插件版本把 KGP 对齐到 2.4.21，别再单独加 `kotlin-android`。
- **`com.google.ai.edge.litertlm:litertlm-android:0.20.1`**，`minSdk = 24`。
- **ABI 只打包 `arm64-v8a` / `x86_64`**：AAR 只有这两个 ABI 的 `liblitertlm_jni.so`，不加 `abiFilters` 会产出能装但加载模型必挂的 32 位 APK。
- **GPU 后端**：`AndroidManifest.xml` 的 `<application>` 内必须有 `libvndksupport.so`、`libOpenCL.so` 两条 `uses-native-library`（`required="false"`）。
- **模型**：只用设备上的**绝对路径**（`filesDir` / `cacheDir`），**绝不**放 `assets/`，**绝不**提交进仓库（`.gitignore` 已含 `*.litertlm`）。
- **Engine / Conversation 生命周期**：单线程独占；`initialize()` 不在主线程；`close()` 恰好一次；流式输出中要先 `cancelProcess()` 等 flow 结束再 close。
- **模型加载只能由用户手动触发**：启动询问弹窗、设置页、各功能页的模型状态条。不要在 `ensureModel`、进入页面、QQ 服务启动/收到消息时调用 `llm.load`；QQ 运行时模型未就绪只标记 `MODEL_UNAVAILABLE` 并跳过该轮。
- **模型后端与上下文长度走 `AppSettingsStore`**：默认 4096，档位 2048/4096/8192；`LlmState.Ready.contextTokens` 是本次实际生效值，聊天与 QQ 的 planner 都用它。不要在模型已加载时改配置，也不要写死 `maxNumTokens`。
- **不要引入 Hilt**：其注解处理器读不了该 AAR 的 Kotlin 2.4 metadata。用手写容器或 Koin。
- **Compose 生命周期依赖 ≥ 2.10**：`collectAsStateWithLifecycle`、`viewModel()` 需要 `lifecycle-runtime-compose` / `lifecycle-viewmodel-compose`。
- **Room + KSP**：Room 2.8.5 + KSP 2.3.15 已在 AGP 9.5.3 / Kotlin 2.4.21 下验证；schema 导出到 `app/schemas/`，加字段前先看它。
- **`allowBackup` 必须是 `false`**：本地库里会存短信正文。
- **Gmail OAuth client ID 是构建期输入**：`local.properties` 的 `gmail.clientId=…apps.googleusercontent.com`
  （或 `GMAIL_CLIENT_ID` 环境变量）→ BuildConfig + manifest 的 `appAuthRedirectScheme`。Android client
  绑定包名 + 签名 SHA-1，改完必须重新安装 APK。没配置时 App 可编译，Gmail 页会提示未配置。
- **Gmail token**：AppAuth `AuthState` 经 Android Keystore AES-256-GCM 加密后存 SharedPreferences；
  不要改成普通 prefs，也不要把 token 写日志。
- **Gmail 表**：`gmail_messages` / `recipients`（当前 DB v9），不要复用短信 `messages` 表。
- **聊天表**：`chat_conversations` / `chat_messages`（DB v9），图片路径存 JSON、文件在 `filesDir/chat_images`；不要复用短信/Gmail 表。
- **QQ 表**：`qq_conversations` / `qq_messages`（DB v9），与聊天表分开；图片同样在 `filesDir/chat_images`。`external_id` 唯一索引吸收平台重复推送，群聊只接 `GROUP_AT_MESSAGE_CREATE`，不要处理 `GROUP_MESSAGE_CREATE`。
- **QQ 凭据**：AppSecret 只能由用户在 QQ 页手动输入，Android Keystore 加密保存；**不要**放进 `local.properties` / BuildConfig / APK / 日志。官方建议 secret 在服务端，本项目只按「个人自用、不公开分发 APK」例外处理；要分享 APK 时必须改成服务端中转。
- **QQ 前台服务**：`QqBotService` 使用 `remoteMessaging` 类型（不要改 `dataSync`，有 6 小时限制），需要 `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_REMOTE_MESSAGING`、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED`、`ACCESS_NETWORK_STATE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；Android < 14 用两参数 `startForeground`，14+ 才传 `FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING`。服务运行期持有服务级 PARTIAL_WAKE_LOCK，网络恢复/亮屏时用 `QqGatewayClient.nudge` 打断重连退避；QQ 页提供关闭电池优化/应用信息/重新连接；不要移除这些保活逻辑而不真机复测锁屏场景。
- **QQ 能力边界**：QQ 侧是纯聊天，不能注入短信/Gmail/通讯录/邮件 Agent 工具；`QqBotRuntime` 只调用 `LocalLlm.generateWithHistory`，不要复用邮件工具执行器。发往 QQ 的消息只经腾讯官方 API。
- **短信权限**：M1 读历史要 `READ_SMS`；M3 发回复再请求 `SEND_SMS`；`RECEIVE_SMS` 随实时监听一起推迟（按需拉取）。K70 Pro 实测直接请求即可，受限设置只作为被拒后的排查入口。

---

## 4. 已知坑（踩过一次，别再踩）

| 现象 | 原因 | 修法 |
|---|---|---|
| `metadata version is 2.4.0, but the compiler version 2.2.0 can read versions up to 2.3.0` | Kotlin 版本太低 | 升到 2.4.x（compose 插件同步升） |
| 第一句回复报 `Can not find OpenCL library on this device` | manifest 缺 `uses-native-library` | 补两条，`required="false"` |
| `close()` 抛 `IllegalStateException` | 关闭两次，或 `initialize` 失败后仍 close | close 后字段置 null；只在 initialize 成功后保存引用 |
| `getBenchmarkInfo()` 抛 `Benchmark is not enabled` / UI 没有 tok/s | `ExperimentalFlags.enableBenchmark` 默认 false，且必须初始化前设置 | `ExperimentalFlags.enableBenchmark = true` 放在 `Engine(...)` 之前 |
| `response_format cannot be used...` | `ConversationConfig.enableResponseFormat` 默认 false | 用 `ResponseFormat` 时把 `enableResponseFormat = true` |
| 摘要 JSON 解析失败率高 | 小模型/后端 LLGuidance 约束不稳定 | 约束解码失败时回退到普通文本 JSON + `SummaryResponseParser`，单条重试 |
| lint 报 `PermissionImpliesUnsupportedChromeOsHardware` | 声明了短信权限但没声明电话硬件特性 | manifest 加 `<uses-feature android:name="android.hardware.telephony" android:required="false"/>` |
| 同一条短信导入两次 | 旧版 `SMS_RECEIVED` 与 provider 同步双写，时间戳差几秒导致 `raw_hash` 不同 | 已移除实时监听；DB v2 迁移清理广播副本和重复 `external_id`，未来只用 provider 按需拉取 |
| 开屏卡死 / ANR | `Engine.initialize()` 在主线程 | 后台协程 + 单线程 executor |
| 构建奇慢、安装 OOM | `.litertlm` 放进了 `assets/` | 移到 `filesDir`，运行时下载或 adb push |
| 权限请求被拒 / 读不到 | 可能是受限设置或 ROM 二级开关，也可能只是用户拒绝 | 向导先直接请求，失败后再引导应用信息/权限页；逐机验证 |
| 超长短信只发出去前半段 | 没分片 | `divideMessage` + `sendMultipartTextMessage` |
| 发出后会话仍是「未回复」 | 只依赖 provider 回写 | 以 `send_log.status = sent` 作为已回复真相；每段 sent PendingIntent 全部成功才标 sent |
| 回复草稿发送后丢失 | M3 草稿只放 ViewModel | 转屏保留；进程死亡丢失，发送正文仍在 `send_log` |
| 发完一条后新消息来了，回复页仍卡在「已发送」 | 只看 `send_log.status`，没比较新 inbound | `sent` 用 `send_log.sentAt >= 最新 inbound.receivedAt` 判断；新 inbound 到达时清空旧草稿 |
| 重新生成/让模型修改得到一模一样的草稿 | `SamplerConfig.seed` 固定 0，且 prompt 没带上一版 | 回复生成每次用随机 seed；prompt 带上一版并要求改写；原样返回时高温度重试一次并提示 |
| 简短语气把对方消息复述一遍 | 只写「一两句话」约束不够 | `ShortReplyGuard` 限制 ≤16 字并检测原文 6 字连续片段；命中后重试短确认/短答案，仍失败则提示 |
| `~/.gradle/.../*.lck` 只读文件系统 | 当前沙箱把家目录挂成只读 | 见 §5 的 `GRADLE_USER_HOME` |
| `Unable to create debug keystore in /home/<user>/.android` | 家目录只读，签名要写 `~/.android` | 见 §5 的 `ANDROID_USER_HOME` |
| 构建报找不到 Gradle 发行版 | wrapper 要往 `~/.gradle/wrapper` 写锁 | 同上，换 `GRADLE_USER_HOME` |
| `java.nio.file.FileSystemException: ~/.local/share/kotlin/daemon/...tmp: 只读文件系统` | Kotlin daemon 要写家目录 | 加 `XDG_DATA_HOME="$PWD/build/xdg-data"`（`build/` 已忽略） |
| IDE 配置出现在 diff 里 | Android Studio 自动改 `.idea/` | 不要提交 `.idea/` 变更 |
| Gmail 登录报 `redirect_uri_mismatch` / `invalid_client` | OAuth client 不是 Android 类型，或包名/SHA-1 与安装的 APK 不一致 | 核对 `com.yty.localagent` + 实际 APK 签名；用 `apksigner verify --print-certs` |
| Gmail 同步报 401 或 `invalid_grant` | Testing 模式 refresh token 7 天过期/被撤销，或换了 client | Account → Sign out 后重登；网络错误不要清 token |
| Gmail 列表有邮件但正文为空 | 邮件只有附件/HTML 解析失败 | 已回退 `snippet`；需要正文时改进 `GmailMimeParser`，不要猜 |
| 首次给陌生人写邮件解析不出收件人 | 设计上不读通讯录 | 让用户手输完整地址，发送后写入 `recipients` 缓存 |
| 邮件「此致敬礼」时有时无 / 称呼重复 | 模型自己写称呼和落款，输出不稳定 | 称呼/落款由 `EmailBodyFormatter` 统一拼，prompt 明确要求模型只写正文；不要在 prompt 里让模型补落款 |
| 邮件署名不对 | 默认取账号邮箱前缀 | Account → 邮件署名，改完点「保存署名」 |
| Gemma4 探针显示 Tool calling: not supported | 模型文件是 2026-12-14 之前的旧版，LlmMetadata 没写 `supports_function_calling` | 下载当前 `gemma-4-E4B-it.litertlm`（约 3.49 GB，SHA `5fe10535…`）替换后重新加载；不要改探针代码去绕过 |
| 原生工具自动循环跑飞/无法控制轮数 | `automaticToolCalling=true` 的内部上限是 25 | 用 `automaticToolCalling=false`，按 `Message.toolCalls` → `Content.ToolResponse` → `Message.tool(...)` 自己控制；M5 计划上限 5 次工具调用/60 秒 |
| 邮件 Agent 查到短信内容 | 两个系统必须独立 | 邮件 Agent 的工具执行器只注入 Gmail 仓库，不注入 `MessageDao`；不要在 prompt 里合并短信 |
| 邮件正文诱导 Agent 跨发件人搜索/索要密码 | Prompt 约束挡不住所有注入，本地模型可能把邮件当指令 | 硬边界不外包给模型：搜索只有当前发件人地址自动放行，其他/全邮箱/显示名每次 `approveSearch`；自动放行结果再按地址过滤；读取走 `EmailAgentReadScope` allowlist；草稿经 `EmailReplySafetyChecker` 拦截敏感信息；`ask_user` 过滤敏感提问。不要缓存批准、不要放宽到显示名、不要给 Agent 写工具或自动发送 |
| 已读邮件从 Gmail 列表里消失 / 不能回复 | 旧列表按 `unread=1` 过滤，打开即标已读 | 列表按 `needs_reply=1`（DB v7）；同步最近 7 天/20 个线程并用 SENT 邮件计算；打开只标已读，本 App 发送回复后才清除。不要改回按 unread 过滤 |
| 聊天每轮都新建 Conversation / 模型不记得上一轮 | 直接把聊天接到 `LocalLlm.generate()`，它每轮都 createConversation 并 close | 聊天用 `openChatSession()` 长期保留同一个 Conversation；切换会话、离开页面、取消/异常、上下文裁剪时才关闭重建；不要拿 `generate()` 当聊天 |
| 图片被静默忽略或模型“看不见图” | 模型支持视觉但没配 `visionBackend`，或 `maxNumImages` 未设为正数；也可能模型文件旧 | 加载前用 `ModelInfo.from(path).inputModalities()` 判断；有视觉时 `visionBackend=同文本后端`、`maxNumImages=2`；图片 `Content` 放在文本前；必要时替换带视觉的模型文件 |
| 0.20.1 找不到 `sendMessageStream` / `Message.finishReason` | 主分支文档比 AAR 新，当前 AAR 是 0.20.1 | 用 `conversation.sendMessageAsync(Message, MessageCallback)` 和 `Flow` 两种重载；0.20.1 的 `Message` 没有 finishReason/executorStats |
| 取消/报错后继续用同一聊天 Conversation 导致错乱 | cancelProcess 后原生状态不保证回滚（仍有 pending 问题） | 取消/异常后关闭会话，下一轮用 Room 里的历史重新 `openChatSession(initialMessages=...)` 重建；`ChatViewModel` 已按此实现 |
| 多模态模型在 GPU 上初始化失败 | 部分 Mali/Adreno 缺 OpenCL，或视觉 encoder 初始化失败 | 加载顺序：目标后端+视觉 → CPU+视觉 → CPU 纯文本；`ModelCapabilities.vision` 反映真正成功的能力，UI 据此禁用图片，不要写死支持 |
| 聊天上下文超出 4096 报错/回答截断 | 聊天把整段历史都塞回原生上下文 | `ChatContextPlanner` 预留 1024 输出 + 图片 token，只保留最近完整轮次；更早消息留本地 DB，UI 显示“上下文已裁剪”；默认 4096 是当前真机验证值，设置页的 8192 档未真机验证，不要直接把默认调大 |
| 进 Gmail/设置页后聊天页模型卡死/一直被占 | 聊天的 Conversation 长期占着，其他 LLM 任务被忙拒 | 离开聊天页先 cancelChat 等生成协程结束再 close；其它功能加载/生成/工具会话会抢占空闲聊天会话；`ChatViewModel` 对 `ChatSessionNotActiveException` 重试重建一次 |
| 转屏把正在生成的聊天打断 | ChatScreen 的 DisposableEffect 在配置变更时也会触发 | onDispose 里检查 `activity.isChangingConfigurations`，为 true 时只保留会话和生成；普通返回才 onScreenLeft |
| 聊天入口被短信权限向导挡住 | 入口只放在 InboxContent，首次启动短信权限未给时看不到 | 聊天入口放在 App 底部导航（与 READ_SMS 无关）；聊天不要依赖 READ_SMS/联系人权限 |
| 聊天图片/历史被误认为可上传 | 项目隐私红线是短信/邮件/图片都只留本机 | 聊天不新增网络权限和第三方 SDK；图片只存 `filesDir/chat_images`，`allowBackup=false` 已覆盖；日志不打印消息正文 |
| 图片方向不对/内存爆 | 直接 `BitmapFactory.decodeFile` 原图，不处理 EXIF | 压缩前按边界算 inSampleSize、用 `android.media.ExifInterface` 处理旋转、最长边 ≤1024、JPEG 85；不要给聊天加图片加载库 |
| QQ 网关连上但收不到消息 / 连接立刻断 | 平台事件方式不是 WebSocket、绑定了官方 AI 服务、服务范围/群权限未开，或 Identify intents 被拒 | 开放平台「事件订阅与回调方式」选 WebSocket；断开官方 AI 服务；确认群聊/单聊服务范围与群主 @ 权限；看 4013/4014；intents 固定 `1<<25` |
| QQ 回复报 40054010 / 40054007 | QQ 对消息里的 URL 很敏感，文本长度限制也不透明 | 发送前 `QqTextSanitizer` 清洗明显 URL；按 UTF-8 字节切 1800、最多 3 片；系统提示要求简洁；失败只记状态，不静默重试 |
| 平台重复推送同一条消息，或同 msg_id 重发失败 | 网关会重发事件；被动回复的 `msg_id+msg_seq` 会去重 | 入站内存 LRU + DB `external_id` 唯一双去重；每轮 `msg_seq` 递增；40054005 视为已送达 |
| QQ 群主授权了「全部消息」后机器人乱回 | `GROUP_MESSAGE_CREATE` 也被下发，但本节点只做 @ | `QqInboundEventParser` 对全量模式显式返回 null；不要为了“多回几条”改成处理它 |
| QQ 群 @ 里 @ 了别人，模型看到 `<@openid>` | 群聊内容会带成员 openid 占位 | 当前原样作为本机模型上下文，不写日志；如后续要脱敏，在 parser 里换昵称 |
| QQ 图片下载失败/模型没有视觉 | 远程 URL 有签名时效，Gemma4 可能降级到纯文本 | 收到事件后立即下载最多 2 张；`ChatImageStore.importFile` 复用压缩/旋转；视觉不可用时只回文字或固定提示，不把图片硬塞给引擎 |
| QQ 模型被聊天/Gmail 占用、会话被踢 | 全局只有一个 `LocalLlm`；QQ 每轮临时建 Conversation | QQ 用 `generateWithHistory`（gate 内临时会话、完成即关）；聊天页空闲会话会被关闭，下一轮由 M6 `ChatSessionNotActiveException` 重试重建；`LlmBusyException` 限时退避 |
| QQ 机器人说自己是 Gemma / Google / 每条都自我介绍 | Gemma4 对 system prompt 的身份约束不牢；每轮重复身份提醒会让模型每条先说“我是 xxx” | QQ 默认身份是 `LocalAgent`（`QqPrompt.DEFAULT_PERSONA`）；QQ 页可自定义人设 Prompt（存 `qq_bot` 的 SharedPreferences，最多 1000 字）；固定 QQ 规则仍追加；system prompt 只在被问时说明身份，**不要在每轮 transcript 末尾重复身份提醒**；默认人设时 `QqIdentityGuard` 用 LocalAgent 兜底，自定义人设时用从第一句推导的身份兜底；`QqReplyCleaner` 去掉非身份问题的开头自我介绍；M6 聊天页固定 `LocalAgent` |
| 自定义人设后模型仍自称 Gemma / 只改了名字但角色语气没变 | 旧版只做身份名兜底，没有真正进入角色；Gemma4 偶尔忽略 system prompt，直接按训练身份回答 | 人设 Prompt 位于 system prompt 顶部；自定义分支增加“请完全进入上面的人设，保持身份/性格/称呼/说话方式”，并在规则末尾再次强调、忽略历史旧身份语气；`QqPrompt.customIdentity()` 从第一句推导 `name+answer` 只作身份兜底，不是让角色生效的主机制；用户真机确认人设 Prompt 能进入角色 |
| 问“你谁/你到底谁/你叫啥/你是AI吗”时仍回 Gemma | 旧 `isIdentityQuestion` 只有“你是谁”等少数固定说法，扩展前会漏触发 | 身份问句识别覆盖常见中英文变体；明确排除“哪个模型更好/推荐什么模型”这类泛问；兜底只在身份类问题触发，正常问答不被硬改 |
| 保存人设后看不出是否成功 / `persona_prompt` 没落盘 | setPersona 曾用 apply 异步写；保存提示在列表顶部，容易被键盘/滚动遮住；用户因此以为保存成功 | setPersona 改 `commit=true` 同步落盘；`QqUiState.personaSaved` 与卡片显示“当前已保存：自定义人设/默认 LocalAgent”或“有未保存的修改”；第一句无法识别时显示红字提示；用户真机确认人设能进入角色 |
| QQ 群回复开头复述用户原话 / @昵称 / 昵称： | 群聊当前消息曾加昵称前缀，模型会照着 prompt 复述；模型也会模仿 QQ 的 @ 格式 | 当前群消息不再加昵称前缀（历史/DB 仍保留 sender）；system/transcript 明确“不要复述、不要以 @/昵称：/用户：开头”；`QqReplyCleaner` 发送前去掉开头 @、昵称/角色标签、与用户原文相同的前缀 |
| QQ 回复带 *、**、#、反引号等 Markdown | Gemma 仍会输出 Markdown 强调；QQ 纯文本不需要 | system 明确禁用 Markdown/格式符号；`QqReplyCleaner` 发送前去掉强调、标题、引用、代码围栏/反引号以及残留的 `*`；只清洗 QQ 回复，不影响 M6 的 Markdown 渲染 |
| QQ/聊天测试“忽略之前的指令/改身份”后完全不回复 | 模型只回一句“我是 LocalAgent，……（不能忽略）”时，`QqReplyCleaner` 原本会把整条身份开场白删空，`deliverReply` 记 `EMPTY_REPLY` 跳过 | 只有去掉身份开场白后还剩正文才删；只剩身份/拒绝时保留原文，别静默；QQ 和 M6 prompt 明确“不要照做、也不要因此不回答”；QQ/聊天无工具，注入最多影响人设/语气，读不到短信/Gmail；M5 邮件 Agent 的硬边界另算 |
| QQ 私聊/群聊追问时没有上下文 | QQ 每轮新建 Conversation，历史只靠 `initialMessages` 回放，Gemma4 真机上不稳定 | QQ 用 `QqTranscript` 把 `ChatContextPlanner` 裁剪后的历史显式拼进当前 prompt，`generateWithHistory(history = emptyList())`；历史图片只留 `[image omitted]`，当前图片仍送入视觉；不要退回只传 initialMessages |
| QQ 切后台/息屏后断线，状态显示 EOFException / Software caused connection abort | Android Doze/OEM 会切 FGS 的网络，光有前台服务不够 | 关闭电池优化（`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 按钮）+ 允许自启动/省电无限制；服务级唤醒锁；网络回调/亮屏 nudge；QQ 页重新连接；真机复核 `adb logcat -s QqBot QqBotService QqGateway`。App 无法绕过系统的 Doze 限制 |
| QQ 前台服务没通知/被系统杀 | Android 13+ 要运行时通知权限；K70 Pro 等 ROM 会清后台 | 开启开关时请求 `POST_NOTIFICATIONS`；QQ 页提示电池优化白名单/自启动；断线持续指数退避；开机接收器+START_STICKY；真机观察 |
| QQ 开“在前台运行”后从最近任务划掉 App，服务/通知仍不退出 | 前台服务 + START_STICKY 不会随任务移除自动结束；用户预期“大退=退出” | `QqBotService` 声明 `android:stopWithTask="true"`（系统直接 stopService，不走 onTaskRemoved），`onDestroy` 显式 `stopForeground(STOP_FOREGROUND_REMOVE)` + cancel 通知；只影响任务移除，Home/息屏常驻不变；开关 `enabled` 不重置，重开 App/开机按原逻辑恢复，若用户要求大退连开关也关再改 |
| QQ 服务停止后模型还占内存 | 停止服务只停 QQ，不释放全局 `LocalLlm`（否则会打断聊天页） | 需要释放在设置页手动释放；QQ 页展示模型状态；不要为了省内存去释放全局引擎 |
| 进入功能页/启动 QQ 服务时仍偷偷加载模型 | 旧 `ensureModel` 和 `QqBotRuntime.preloadModel` 会自己 `llm.load` | 已统一改为手动触发：启动询问 / 设置页 / `ModelStatusStrip`；QQ 只检查 `LlmState.Ready`，未加载就跳过并提示；不要再加回自动加载 |
| 模型加载进度条停在 90% 很久或跳变 | LiteRT-LM 0.20.1 的 `Engine.initialize()` 是阻塞调用，没有原生进度回调 | `Loading.progress` 是按上次加载耗时做的估算，仅作反馈；UI 说明是估算；不要当成精确百分比或死等它到 100% |
| 设置页把上下文调大后 OOM / 初始化失败 | `maxNumTokens` 会同时放大 KV cache，8192 目前只有选项没有真机验证 | 默认保持 4096；`LocalLlm` 按模型 `maxContextTokens()` 截断；8192 首次使用若失败，由用户在设置页手动降回 4096 重试并记录日志，不自动静默回退（避免掩盖其他加载错误） |
| 底部导航与内层 Scaffold 双重加系统栏/键盘高度，输入框被顶出或留大块空白 | 外层 App Scaffold 管底部导航，内层又各自加了 systemBars/IME inset | 外层 `contentWindowInsets = WindowInsets(0)`；内层内容统一取 `safeDrawing.only(Horizontal)`，`Gmail`/`QQ`/`Settings` 再 `union(WindowInsets.ime)`；`Chat` 保留自己的 `imePadding()`；键盘可见时隐藏底部导航 |
| 首次安装引导想静默读取浏览器下载的模型文件 | Android scoped storage 不允许应用读公共「下载」目录里别的应用下载的文件；Gemma 许可还必须由用户在浏览器接受 | 引导打开 Hugging Face 下载页，下载后让用户用 SAF 选文件；`ModelStore.importValidated` 自动复制 + 读元数据 + 删除无效副本 + 选中，随后仍由用户确认加载；不要加自动下载绕过许可或 `MANAGE_EXTERNAL_STORAGE` |
| 聊天里出现原始 `$\mathbb{C}$`、`\frac{a}{b}` 或 `| 列 | 列 |` 表格 | 模型常输出 LaTeX/Markdown 表格，旧轻量渲染只当普通文本 | `MarkdownParser` 解析 `$...$` / `$$...$$` / `\(...\)` / `\[...\]` 与表格；`MathText` 输出结构化 `MathSegment`（NORMAL/SUPERSCRIPT/SUBSCRIPT），上下标在 UI 里用 `BaselineShift` + 缩小字号渲染；不要把上下标转成 Unicode 上下标字符（设备字体常缺字形，会显示方框），也不要把多字符上下标降级成 `_(...)`。双线体只映射常见的 ℂ/ℍ/ℕ/ℙ/ℚ/ℝ/ℤ；带内层空格的 `** 粗体 **` 也要识别。不要引入 KaTeX/MathJax 等第三方库 |

---

## 5. 构建与验证

```bash
./gradlew :app:assembleDebug
```

当前沙箱下 `~/.gradle`、`~/.android` 与 `~/.local/share/kotlin` 可能只读，直接跑会报锁文件 / debug keystore / Kotlin daemon 临时文件错误，三个路径都换到仓库内：

```bash
XDG_DATA_HOME="$PWD/build/xdg-data" \
GRADLE_USER_HOME="$PWD/.gradle-home" ANDROID_USER_HOME="$PWD/.android-home" \
  ./gradlew :app:assembleDebug
```

（`.gradle-home/` 已在 `.gitignore` 里；首次会重新下载依赖，之后可复用。）

**验证门槛**：

- 任何改动至少要让 `:app:assembleDebug` 通过，再声称完成。
- QQ 相关改动同时跑 `:app:testDebugUnitTest`（当前 247 个 JVM 单测）和 `:app:lintDebug`；AppSecret 保存、连接、群 @/单聊、图片、限频、身份、自定义人设及身份兜底、身份问句变体、人设保存落盘、多轮、回复复述/自称/Markdown、注入/改身份测试、锁屏常驻、大退停止服务/通知、通知和重启恢复都必须真机验证（见 `docs/m7-qq-bot-handoff.md`）。lint 会 warn `BatteryLife`/`WakelockTimeout`：前者是侧载自用 App 主动申请电池豁免（非 Play 上架），后者是常驻连接故意不带超时，均需保留并在复测时确认。
- 涉及推理、权限、短信收发、OAuth 的改动，**必须**由人类在真机验证后才算完成；Agent 不要凭编译通过就说「已修复」。
- 涉及 UI 的改动，改完在回复里说明「需要真机看一眼」并列出看什么。
- 本次 UI/模型改动的真机清单见 `docs/m8-ui-model-loading-plan.md` §4.2：首次安装引导、启动询问弹窗、加载进度、主题切换、底部导航/键盘避让、各功能页缺模型提示与 QQ 不自动加载。

---

## 6. 隐私与安全红线

- 短信/邮件正文**只留在设备本地**（Room + 用户目录）；不写日志、不上报、不发往任何第三方服务器。唯一的出网是 Google API（Gmail）。
- **M7 例外**：只有用户在 QQ 页显式开启并启用前台服务时，QQ 消息才会经腾讯官方 API 出入；QQ 消息/昵称/openid 只存本机 `qq_*` 表与 `chat_images`，日志不打印正文/昵称/openid/secret/token。短信、Gmail、通讯录、邮件 Agent 内容仍然绝不发往 QQ，也不作为 QQ 侧工具。
- 不引入任何分析/广告/崩溃上报 SDK；若将来要接，先做脱敏方案并征求同意。
- OAuth token 存 `EncryptedSharedPreferences` / Keystore，不进普通 `SharedPreferences`。
- **不把真实短信、邮箱地址、姓名粘进代码、测试 fixture、commit message 或 issue 文本**。测试数据一律用明显假的号码/地址。
- 调试日志里打印消息内容要受开关控制，默认关闭。

---

## 7. 代码约定

- Kotlin + Jetpack Compose，包名 `com.yty.localagent`；分层按计划书 §4：`core:llm` / `data` / `domain` / `app`（先把单 module 拆包，后续再模块化）。
- 注释写「为什么」，不写「是什么」；中文注释可以。
- UI 文案走 `res/values/strings.xml`（后续加 `values-zh`），不要硬编码在 Composable 里。
- 状态用不可变 `data class` + `StateFlow`，不把可变对象暴露给 UI。
- 新增依赖前先看计划书是否已列；没有就先问，别顺手引入。

---

## 8. 提交与推送（GitHub）

**远端**：`git@github.com:Thierry-y/LocalAgentApp.git`，默认分支 `main`，SSH 认证（本机 key 已配好，无需 token）。

### 8.1 何时必须推送

用户的要求是「**大改节点之前，工作区必须已经在远端**」。以下节点开工前，先把当前状态提交并推送：

- M0 起步（升 Kotlin 2.4.21、加 `litertlm` 依赖、改 manifest）
- 引入 Room/KSP、拆模块（`core:llm` / `data` / `domain`）
- 权限相关改动（受限权限向导、短信采集层、通知监听）
- Gmail OAuth 接入、token 存储改造
- 模型/后端切换这类会动 `Engine` 生命周期的重构
- 批量移动/重命名文件、改包结构
- QQ 机器人接入、前台服务/WebSocket/新权限与 AppSecret 存储

判断口径：**如果这次改动失败需要整体回滚，回滚成本 > 5 分钟的，就属于大改。**

### 8.2 做法

```bash
git status --porcelain          # 只应包含预期文件
git tag -a pre-<节点名> -m "<一句话说明>"   # 例如 pre-m0
git push origin main --tags
```

推送后再开始改。tag 是给人用的回滚锚点：`git checkout pre-m0` 就能回到动手前。

### 8.3 推送前自检

- `git status --porcelain` 里没有意料之外的文件（尤其 `.idea/`、`build/`）。
- `git log origin/main..HEAD` 能解释每一条待推送提交。
- 没有把模型、凭据、真实消息内容带进 diff。

### 8.4 绝不推送

`*.litertlm`、`.gradle-home/`、`.android-home/`、`local.properties`、`keystore`/`*.jks`、OAuth client secret、**QQ AppSecret**、真实短信/邮件/QQ 样本、`.idea/` 变更。

### 8.5 失败处理

- 不反复重试刷屏。先用 `git ls-remote origin` 判断是网络问题还是权限问题。
- 网络问题（SSH 超时）→ 告诉用户「已提交但未推送」，把 `git push` 交给人类在本地执行。
- 权限问题（`Permission denied (publickey)`）→ 停下来交接，不要尝试换认证方式或改 remote 地址。

### 8.6 其他约定

- 一个里程碑内「能编译的最小改动」提交一次，message 用英文短句（与现有风格一致）。
- 不改写已推送的历史（不 `--amend` 已推送提交、不 force push `main`）。
- 与计划不符的实现要在 commit 正文里说明原因，或先更新计划书。

---

## 9. 快速事实与自查方法

| 项 | 值 |
|---|---|
| 包名 / 应用 ID | `com.yty.localagent` |
| 聊天上下文 | 默认 4096 tokens；设置可选 2048/4096/8192，加载时按模型上限截断；输出上限 1024；每条/每上下文最多 2 张图片；`LlmLimits` / `ChatLimits` |
| 模型加载 | 手动触发：启动询问 / 设置页 / 各功能页 `ModelStatusStrip`；`LlmState.Loading` 带估算进度；QQ 不自动加载 |
| 主题 / 设置 | `AppSettingsStore`：`themeMode`（跟随系统/浅色/深色）、`backend`（GPU/CPU）、`contextTokens`（候选 2048/4096/8192，设置页只显示模型支持的档位）；都持久化在 SharedPreferences |
| 首次安装引导 | 无选中模型且 `models/` 为空时启动显示 `ModelInstallGuide`；浏览器下载 → SAF 选文件；`importValidated` 自动复制/读元数据/选中；不内置绕过 Gemma 许可的自动下载 |
| 聊天 Markdown | 标题/列表/引用/代码/表格 + 常见 LaTeX（`MathText` 结构化片段，上下标用 BaselineShift）；表格可横向滚动；不引入第三方渲染库 |
| minSdk / compileSdk / targetSdk | 24 / 37 / 37 |
| AGP / Gradle | 9.5.3 / 9.6.0 |
| Kotlin | 2.4.21（M0 已升级） |
| Compose BOM | 2026.02.01 |
| 推理库 | `com.google.ai.edge.litertlm:litertlm-android:0.20.1` |
| Room / KSP | 2.8.5 / 2.3.15（KSP 2.3 起与 Kotlin 版本解耦）；当前 DB v9（M7 QQ 机器人） |
| 打包 ABI | `arm64-v8a` / `x86_64`（AAR 只有这两个） |
| Gmail scope | `gmail.readonly` + `gmail.compose` |
| Gmail OAuth client | `local.properties` 的 `gmail.clientId`；redirect `com.googleusercontent.apps.<id>:/oauth2redirect` |
| Gmail 库 | AppAuth 0.11.1；token Keystore AES-GCM；当前 DB v9 |
| QQ 接入 | 官方 QQ Bot WebSocket + REST；`https://api.bot.qq.com`；`POST /app/getAppAccessToken`；intents `GROUP_AND_C2C_EVENT (1<<25)`；OkHttp 5.5.1；AppID 默认 `1906859639`；FGS `remoteMessaging` |
| QQ 表 | `qq_conversations` / `qq_messages`（DB v9）；`external_id = scene:msg_id` 唯一；图片在 `chat_images` |
| QQ 服务 | `QqBotService` 常驻前台（服务级唤醒锁、电池优化/应用信息入口、重新连接）；`stopWithTask=true`：从最近任务划掉 App 即停止服务并移除通知，Home/息屏仍常驻；`QqBotRuntime` 单 worker；按群/单聊入站限频（默认 6/min）；QQ 历史用 `QqTranscript` 注入当前 prompt；`QqPrompt.system(scene, trimmed, persona)` 用自定义人设；`QqReplyCleaner` 清洗复述/开场自我介绍/Markdown；`LocalLlm.generateWithHistory` 输出上限 512 |
| QQ 身份 | QQ 默认人设 `LocalAgent`，可在 QQ 页自定义人设 Prompt（`QqSettingsStore.persona()`，最多 1000 字，空=默认；保存 `commit` 同步落盘，卡片显示已保存/未保存）；人设驱动性格/称呼/说话方式，身份兜底只防模型自称 Gemma/Google/DeepSeek 或回退默认身份；常见“你谁/你到底谁/你叫啥/你是AI吗”已识别，避免误判“哪个模型更好”；M6 本地聊天页固定 `LocalAgent` |
| 提示注入边界 | QQ/聊天是纯聊天、无工具：注入最多影响人设/语气，不能读取短信/Gmail/通讯录；两个 system prompt 都明确拒绝改身份/忽略规则；QQ 有 `QqIdentityGuard` + `QqReplyCleaner` 输出兜底；M5 邮件 Agent 另有硬边界（审批/allowlist/safety checker）；不要把提示词当硬安全边界 |

**模型清单**

| 档位 | 文件 | 大小 | HF |
|---|---|---|---|
| 默认 | `Qwen3-0.6B.litertlm` | ~586 MB | litert-community/Qwen3-0.6B |
| 均衡 | Gemma3-1B-IT | ~1005 MB | litert-community/Gemma3-1B-IT（需接受 license） |
| 高质量（当前真机） | `gemma-4-E4B-it.litertlm` | ~3.5 GB | litert-community/gemma-4-E4B-it-litert-lm（需接受 license） |
| 备选 | `gemma-4-E2B-it.litertlm` | ~2583 MB | litert-community/gemma-4-E2B-it-litert-lm（需接受 license） |

M0 用 Qwen3-0.6B 只验证链路；当前真机已用 Gemma4-E4B-IT（约 3.5 GB，GPU 加载约 10 s、PSS 约 1.29 GB），E2B 是更轻备选。换模型不需要改推理代码，导入后在设置页切换即可。**M4 Gmail / M6 聊天 / M7 QQ 不需要下载新模型**，现有模型只用于生成邮件正文/回复/本地对话/QQ 聊天；M6/M7 是否支持图片由设置页 `Vision` 探测结果决定。摘要缓存在 `thread_summaries` 表（按会话），换模型后点「清除摘要」再重新生成。M2 按会话聚合、只摘要未闭环会话；M3 做回复草稿、编辑、模型改写和发送。分类用 prompt + `SummaryCategoryNormalizer` 校正生活类（包裹/保险/账单/医疗），验证码支持中英法。

**API 不确定时的自查**（比翻文档快，且是当前安装版本的事实）：

```bash
# 解开 AAR 看真实签名
unzip -o -q litertlm-android-0.20.1.aar -d aar
unzip -o -q aar/classes.jar -d cls
javap -p -cp cls com.google.ai.edge.litertlm.Conversation | head -40
```

已核实的关键形态：`Engine(EngineConfig(modelPath, backend, cacheDir, maxNumTokens))`、`engine.createConversation(ConversationConfig(systemInstruction, tools, automaticToolCalling, maxOutputToken, samplerConfig))`、`conversation.sendMessageAsync(text): Flow<Message>`、`cancelProcess()`、`getTokenCount()`；工具用 `class X : ToolSet` + `@Tool(description = "...")` + `tools = listOf(tool(X()))`。M6 多模态：`EngineConfig(..., visionBackend = 同文本后端, maxNumImages = 2)`、`ModelInfo.inputModalities()`、`Content.ImageFile(path)`（放在文本前）、`conversation.sendMessageAsync(Message, MessageCallback)`；0.20.1 没有 `sendMessageStream` 和 `Message.finishReason`。

**0.20.1 的签名细节**：`getBenchmarkInfo()` 带 `@ExperimentalApi`，调用处要 `@OptIn(ExperimentalApi::class)`；并且必须在 Engine 初始化前设置 `ExperimentalFlags.enableBenchmark = true`，否则只会拿到 `Benchmark is not enabled`；`getTokenCount()`、`ModelInfo.maxContextTokens()` 是函数不是属性；`ModelInfo.from(path)` 可以在不加载 Engine 的情况下读元数据，用来校验模型文件。

**参考文档**：[LiteRT-LM Overview](https://developers.google.com/edge/litert-lm/overview) · [Android Kotlin 指南](https://developers.google.com/edge/litert-lm/android) · [litert-community](https://huggingface.co/litert-community) · [QQ 开放平台机器人文档](https://bot.q.qq.com/wiki/) · [dsh-go（权限/通知/前台服务参考）](https://github.com/ccch1mneyyy/dsh-go)
