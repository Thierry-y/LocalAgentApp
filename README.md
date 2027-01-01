# LocalAgentApp

Android 端侧 AI 助理：本地 LiteRT-LM 模型读短信 / Gmail，做会话摘要、分类、回复草稿和本地多模态对话，并可通过 QQ 群 @ / 单聊机器人使用同一个本地模型。所有推理在设备上完成，短信正文只存本地。

## 当前进度

**M0–M3 已完成；M4 Gmail 真机主流程已跑通（登录/收件箱/回复生成），M5 邮件回复 Agent 代码完成并已做防提示注入加固、等待真机验证；M6 多模态对话页代码完成、构建/单测/lint 通过，等待真机验收；M7 QQ 机器人已完成多轮真机反馈修复（身份、多轮、后台断线、群聊复述/自称/Markdown 回复、注入/改身份测试空回复、大退停止服务、自定义人设及身份兜底；用户真机确认人设 Prompt 能进入角色），默认人设 LocalAgent，QQ 页可自定义人设 Prompt，构建/单测/lint 通过，等待整体验收。** 详细的验收记录、决策和坑都在 [docs/litert-agent-plan.md](docs/litert-agent-plan.md) §0 和 §5；M5 计划见 [docs/m5-email-agent-plan.md](docs/m5-email-agent-plan.md)，M6 计划/交接见 [docs/m6-chat-plan.md](docs/m6-chat-plan.md) / [docs/m6-chat-handoff.md](docs/m6-chat-handoff.md)，M7 计划/交接见 [docs/m7-qq-bot-plan.md](docs/m7-qq-bot-plan.md) / [docs/m7-qq-bot-handoff.md](docs/m7-qq-bot-handoff.md)。

| 阶段 | 状态 | 内容 |
|---|---|---|
| M0 | ✅ | LiteRT-LM 0.20.1 / Kotlin 2.4.21、模型导入、GPU/CPU 探针 |
| M1 | ✅ | READ_SMS、Room、历史短信 + 已发送、按需同步、无后台监听 |
| M2 | ✅ | 按会话摘要、只处理未回复会话、分类/紧急度、摘要缓存 |
| M3 | ✅ 核心闭环 | 三语气回复、可编辑、按指令改写、确认发送、分段 + sent 回执 |
| M4 | 🟡 真机主流程已通 | Gmail OAuth、待回复同步、MIME、回复/新邮件起草 + 收件人解析 + 发送 |
| M5 | 🟡 代码完成，待真机 | Gmail 回复 Agent：原生工具调用、5 次/60 秒、ask_user、证据来源；防提示注入（跨发件人搜索批准、读取 allowlist、敏感信息拦截） |
| M6 | 🟡 代码完成，待真机 | 本地多模态聊天：持久会话多轮上下文、流式/停止/重生成、图片输入、会话列表、上下文裁剪、Markdown、Room DB v8 |
| M7 | 🟡 代码完成，待复测 | QQ 机器人：手机前台服务 + 官方 WebSocket（无公网）+ 群 @/单聊 + 纯聊天 + 按会话限频 + Gemma4 图片输入 + 独立 QQ 页 + Room DB v9；已按多轮真机反馈修复身份/多轮/后台断线/回复格式/注入测试空回复/大退停止服务，并支持自定义人设及身份兜底 |

M3 的回复 prompt 已重构为「场景 few-shot + 同 thread 历史参考」。M4 需要一个 Google Cloud Android OAuth client：在 `local.properties` 写 `gmail.clientId=…apps.googleusercontent.com` 后重新构建安装；具体步骤见交接文档。M5 先做 Gmail 回复 Agent（只读工具、5 次工具调用/60 秒、`ask_user`、证据来源），代码完成待真机；已加防提示注入加固。M6 的聊天入口在收件箱顶部「AI 对话 / AI chat」；M7 的入口是同一顶部栏的「QQ / QQ」，AppSecret 在 QQ 页手动录入并存入 Keystore。两者的真机验收步骤见交接文档。

## 快速开始

环境：Android Studio / JDK 17+、Android SDK 37、设备 API 24+（推荐 arm64）。

```bash
# 沙箱/无家目录写权限时用仓库内缓存
GRADLE_USER_HOME="$PWD/.gradle-home" ANDROID_USER_HOME="$PWD/.android-home" \
  ./gradlew :app:assembleDebug

# 完整验证
GRADLE_USER_HOME="$PWD/.gradle-home" ANDROID_USER_HOME="$PWD/.android-home" \
  ./gradlew clean :app:assembleDebug :app:lintDebug :app:testDebugUnitTest --no-daemon
```

APK：`app/build/outputs/apk/debug/app-debug.apk`。

**模型**：不进仓库、不放 assets。把 `.litertlm` 导入 `filesDir/models/`（应用内导入或 `adb push` + `run-as`）。当前真机用 `gemma-4-E4B-it.litertlm`（约 3.4 GB，GPU 加载约 10 s）；Qwen3-0.6B 只用于链路冒烟。

## 关键目录

```
app/src/main/java/com/yty/localagent/
  core/llm/          LiteRT-LM 生命周期、流式/结构化/文本生成
  data/sms/          短信 provider 读取、发送、权限
  data/gmail/        Gmail OAuth/token、REST 客户端、MIME、未读同步、收件人解析
  data/chat/         聊天仓库、图片压缩/存储
  data/qq/           QQ 凭据/设置、token、OpenAPI、WebSocket 网关、运行时调度、状态
  data/db/           Room（messages / thread_summaries / send_log / gmail_messages / recipients / chat_* / qq_*，DB v9）
  domain/summary/    会话聚合、摘要 prompt/解析/规则兜底
  domain/reply/      回复 prompt、场景/历史选择、短回复 guard、发送用例
  domain/mail/       邮件意图解析、正文 prompt、清洗、邮件 schema
  domain/chat/       上下文预算规划、标题、系统 prompt、轻量 Markdown 解析
  domain/qq/         QQ 限频、回复分片、URL 清洗、QQ system prompt
  service/           QQ 前台服务、常驻通知、开机恢复
  ui/inbox/          收件箱、摘要卡片、权限向导
  ui/reply/          语气选择、草稿编辑、模型修改、确认发送
  ui/gmail/          未读列表、邮件详情/回复、一句话写邮件、账号与隐私
  ui/chat/           DeepSeek 风格聊天页、会话抽屉、图片消息、Markdown 渲染
  ui/qq/             QQ 凭据/开关/限频/连接状态/最近会话
```

## 文档

- [实现计划与进度快照](docs/litert-agent-plan.md)
- [M5 邮件回复 Agent 实现计划](docs/m5-email-agent-plan.md)
- [M5 邮件回复 Agent 真机验证交接](docs/m5-email-agent-handoff.md)
- [M6 多模态对话页实现计划](docs/m6-chat-plan.md)
- [M6 多模态对话页真机验收交接](docs/m6-chat-handoff.md)
- [M7 QQ 机器人实现计划](docs/m7-qq-bot-plan.md)
- [M7 QQ 机器人真机验收交接](docs/m7-qq-bot-handoff.md)
- [工作约定与已知坑](AGENTS.md)

## 已知限制

- 实时短信监听未开启；进入收件箱/回复页时按需拉取，可能有一小段延迟。
- 发送只有 `sent` 回执，没有 delivery receipt；回执异常时状态可能停在「正在发送」。
- 回复草稿只在 ViewModel 内存中，进程被杀会丢；已发送正文保存在 `send_log`。
- 双卡默认用系统默认订阅，暂未做 SIM 选择。
- 模型下载/切换管理顺延到 M8；当前需手动导入。M4/M6/M7 不需要新模型。
- Gmail 列表现在是「待回复」：同步最近 7 天、最多 20 个收件箱线程，比对线程 SENT 邮件；已读未回也在列表里，本 App 发送回复后才移出。更早邮件依赖已有缓存或 Agent 搜索。
- 邮件 Agent 的防注入是分层防御：跨发件人搜索每次要批准、自动放行结果按发件人地址过滤、读取只允许当前线程/已批准搜索结果、草稿含密码/验证码/银行卡/密钥会被拦截、`ask_user` 不索要凭据；但本地小模型仍可能被新话术诱导，发送前请核对收件人和正文。
- Gmail 不做 history 增量、附件、HTML 发信和多人收件。
- Gmail 收件人只来自本地缓存 + 近期往来，不读通讯录；第一次给陌生人发信需手输完整邮箱。
- 邮件称呼/落款由 App 统一生成（`你好<收件人>，` + 正文 + `此致敬礼，` + 署名）；署名默认邮箱前缀，可在 Email → Account 修改。
- 聊天上下文窗口固定 4096 tokens、单轮输出上限 1024 tokens；超出后只发送最近完整轮次，更早消息仍留在本地历史；界面会显示上下文已裁剪提示。
- 聊天每条消息最多 2 张图片、上下文最多保留最近 2 张；音频/视频输入、工具调用/联网搜索、Markdown 表格/数学公式/可点击链接还未支持。
- 聊天离开页面（转屏除外）会停止当前生成并关闭原生会话；回来时从 Room 重建上下文。模型是全局独占资源，Gmail Agent/摘要/探针会抢占空闲聊天会话。
- QQ 机器人需要手机联网并保持前台服务；Gemma4 会常驻内存（约 1.29 GB PSS），长期运行需要充电、电池优化白名单和 ROM 自启动权限。停止服务不会自动释放模型，需要时在模型探针页手动 Release。
- QQ 机器人官方通道只能@触发群消息；不读取群内全部消息，不支持语音/视频/文件，也不产出图片。消息必须经过腾讯服务器，且没有发送者白名单：任何能在群里@机器人的人都能触发；限频按每个群/单聊分别计算（默认 6 条/分钟）。
- QQ 机器人默认人设是 LocalAgent，可在 QQ 页自定人设 Prompt（默认值可直接改写，最多 1000 字，只存本机；保存同步落盘，卡片显示“当前已保存”或“有未保存的修改”）。人设段位于 system prompt 顶部，并明确要求完全进入角色（身份、性格、称呼、说话方式）、忽略历史里旧身份语气；纯文本、不复述、不 @ 等固定 QQ 规则仍由 App 追加并优先。身份兜底只防模型自称 Gemma/Google/DeepSeek 或回退默认身份，不是让角色生效的主机制；第一句无法识别时 QQ 页会显示红字提示。身份问句识别覆盖“你谁/你到底谁/你叫啥/你是AI吗”等常见中英文变体，避免误判“哪个模型更好”等泛问。M6 本地聊天页仍固定 LocalAgent。QQ 群聊和单聊共用这份人设；只有被问到时才说明身份，平时不重复自我介绍。
- QQ 多轮上下文通过把历史显式拼进当前 prompt 实现，历史图片只留 `[image omitted]`，当前图片仍可识别。
- QQ 发送前会做纯文本清洗：去掉群聊开头复述的用户原话、`@昵称`、`昵称：`/`用户：` 前缀，以及 `*`、`**`、`#`、反引号等 Markdown 符号；这些清洗只用于 QQ，不影响 M6 聊天页的 Markdown 渲染。
- QQ 常驻现在会持有服务级 CPU 唤醒锁，并要求用户关闭电池优化/允许自启动（QQ 页有按钮）；否则 Android Doze/OEM 仍可能在息屏后切断 WebSocket。停止服务会释放唤醒锁，但 Gemma4 仍常驻，耗电明显。
- 从最近任务划掉 App（大退）会停止 QQ 前台服务并移除通知；按 Home、锁屏、切后台仍保持常驻。开关状态不重置，重新打开 App 或开机时若开关仍开启会自动恢复；若希望大退也把开关关掉，可以再改。
- QQ 侧只有纯聊天，不会注入短信、Gmail、通讯录或邮件 Agent 工具；AppSecret 只由用户在 QQ 页手动输入并走 Android Keystore。当前按「个人自用、APK 不公开分发」设计，若要分享 APK 或给他人使用，应改为服务端中转保管 secret。
- QQ 机器人和 M6 聊天页都是纯聊天、无工具：提示注入最多影响人设/语气，不能读取短信、Gmail、通讯录或文件。两个 system prompt 都明确拒绝“忽略规则/改身份”的请求，QQ 默认与自定义人设下身份类回答都有输出兜底（自定义需第一句可识别）；M5 邮件 Agent 的硬防注入（审批/allowlist/安全校验）是独立的一套，不要把提示词当强安全边界。
