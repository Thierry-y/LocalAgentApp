# M6 多模态对话页（DeepSeek 网页版风格）实现计划

> 状态：2026-12-27 代码完成，`:app:assembleDebug` / `:app:testDebugUnitTest` / `:app:lintDebug` 全量通过；未真机验收（交接见 `docs/m6-chat-handoff.md`）。
> 目标：在现有 LocalAgent 里加入一个完全本地运行的聊天页：Gemma4 多轮上下文、流式输出、
> 图片理解、会话持久化、停止/重生成、Markdown 渲染。UI 参照 DeepSeek 网页版：左侧会话列表、
> 中间消息流、底部圆角输入框。

## 1. 范围

### 1.1 本期做

- **真正的多轮上下文**：同一个对话内复用同一个 LiteRT-LM `Conversation`（KV cache 不断），
  而不是每次重新发整段历史。切换会话/离开页面时关闭；再次进入时用 `initialMessages` 重建。
- **图片输入**：从系统照片选择器选图（不申请存储权限），压缩到最长边 1024 的 JPEG 后存进
  `filesDir/chat_images/`；发送时把图片放在文本之前（`Contents(ImageFile..., Text)`）。
- **多模态开关**：加载模型时用 `ModelInfo.inputModalities()` 判断视觉支持；有视觉才配置
  `visionBackend` 和 `maxNumImages=2`。若视觉引擎初始化失败，自动降级为纯文本并在 UI 禁用图片；
  会话中途切到纯文本模型后，历史图片只以 `[image omitted]` 占位进入上下文，新附图直接拒绝。
- **会话持久化**：Room 新增 `chat_conversations` / `chat_messages`（DB v8），应用重启后历史还在；
  删除会话时一并删除关联图片文件。
- **会话管理**：新建、切换、删除（带确认）；首条用户消息自动成为标题（超长截断）。
- **上下文预算**：Engine 继续用已验证的 `maxNumTokens=4096`；单轮输出上限 1024 tokens；
  超预算时按“最近完整轮次”重建对话，更早的消息仍留在本地历史里、但不再发送给模型，
  UI 给出提示。图片在上下文中最多保留 2 张（超出用文字占位符）。
- **交互**：流式输出、停止、重新生成、复制消息、复制代码块；空气泡显示生成中状态。
- **Markdown**：段落/标题/无序/有序列表/引用/代码块/行内代码/粗体/斜体/链接样式；
  不引入第三方 Markdown 依赖。
- **模型状态**：进入聊天页自动加载已选模型；无模型/加载失败给出跳转模型页的入口。

### 1.2 本期不做（有意推迟）

- 音频/视频输入（Gemma4 支持音频，但需要录音权限、音频解码与 UI，另开节点）。
- 工具调用 / 联网搜索（本地模型没有网络工具；Gmail 的 Agent 工具链路不混进聊天页）。
- 多模型并行会话、分支、导出、重命名、置顶。
- 图片模型输出（Gemma4 文本/图片输入，不生成图片）。
- 每会话独立 system prompt / 参数面板。
- 上下文摘要压缩：本期用“保留最近完整轮次 + 提示”，不做额外的本地摘要调用。

## 2. 关键 API 事实（以 0.20.1 AAR `javap` 为准）

| 能力 | 真实签名/字段 |
|---|---|
| 图片内容 | `Content.ImageFile(absolutePath)`、`Content.ImageBytes(bytes)`、`Content.AudioFile/...` |
| 多模态构造 | `Message.user(Contents.of(listOf(Content.ImageFile(...), Content.Text("..."))))` |
| 引擎开关 | `EngineConfig(modelPath, backend, visionBackend, audioBackend, maxNumTokens, maxNumImages, cacheDir, ...)` |
| 模型能力 | `ModelInfo.from(path).inputModalities()` → `SupportedModalities(text, vision, audio, video)` |
| 原生会话 | `engine.createConversation(ConversationConfig(systemInstruction, initialMessages, samplerConfig, maxOutputToken, thinkingConfig))` |
| 流式 | `conversation.sendMessageAsync(Message): Flow<Message>`（0.20.1 `sendMessageAsync` 名称仍可用） |
| 上下文 | `conversation.getTokenCount()`（函数）、`cancelProcess()`、`close()` |

注意：

- `visionBackend == null` 会关闭视觉执行器；`maxNumImages` 也必须显式给正数，避免视觉输入被静默忽略。
- 0.20.1 的 `Message` 没有 `finishReason`/`executorStats` 字段（主分支文档有，AAR 里没有），
  不要再引用这些字段。
- 图片必须放在文本 Content 之前；这是官方示例和 skills 文档的约定，否则可能降低视觉定位质量。
- `Conversation.sendMessageAsync` 的 Flow 被取消时不会自动 `cancelProcess`，所以应用层取消必须
  先调 `cancelProcess()`，等原生回调真正结束再 `close`/复用。

## 3. 引擎与生命周期

### 3.1 模型加载

1. `LocalLlm.load()` 在读元数据时顺便取 `inputModalities()`，得到 `ModelCapabilities(vision, audio, maxContextTokens)`。
2. 尝试顺序（按模型能力裁剪）：
   - 模型支持视觉：`目标后端 + 视觉` →（GPU 时）`CPU + 视觉` → `CPU 纯文本`；
   - 不支持视觉：`目标后端` → `CPU`。
3. 视觉配置：`visionBackend = 同文本后端`，`maxNumImages = 2`；**不设** `ExperimentalFlags.visualTokenBudget`，
   用 Gemma4 默认 280 tokens/张（按此估算），避免把未验证的全局实验开关带进现有链路。
4. 结果通过 `LocalLlm.modelCapabilities: StateFlow<ModelCapabilities?>` 暴露；`LlmState.Ready`
   仍然保持模型名/后端/降级原因，避免影响 Gmail/探针已有调用。
5. 若最终降级到纯文本，`capabilities.vision=false`，聊天页禁用图片按钮；探针页展示视觉支持状态。

### 3.2 会话独占与抢用

- 聊天会话是“长期活 Conversation”：在聊天页停留期间跨轮次复用。
- 以下操作必须关闭/拒绝聊天会话（沿用 `LlmBusyException` 约定）：
  - 聊天正在生成：`load/release/generate/sendBlocking/openToolSession` 抛忙；
  - 聊天空闲：上述操作自动关闭聊天会话后继续（用户从聊天页切去其他功能时也会在离开时主动关闭，
    这里只是兜底）。
- 聊天页离开时：先 `cancelChat()`（若在生成），等生成协程结束，再 `closeChatSession()`。
  配置变更（转屏/分屏重建）不算离开：`ChatScreen` 检查 `activity.isChangingConfigurations`，保留会话和生成。
- 重新进入/切换会话/上下文压缩时：关闭旧 Conversation，按持久化历史 `initialMessages` 重建。
- 取消/异常后的 Conversation 不保证状态回滚（原生仍有 pending 问题），一律关闭，下一轮重建。

### 3.3 取消的线程安全

聊天流式改用 `MessageCallback` + `CompletableDeferred`，而不是直接 `collect` Flow：

- `onChunk` 在原生回调线程更新内存文本/StateFlow；
- `onDone` / `onError(CancellationException)` 完成 deferred；
- 调用方协程被取消时，在 `NonCancellable` 里 `cancelProcess()` 并等 deferred（带超时兜底日志），
  然后才释放 gate/关闭会话。
- 用户点“停止”只调用 `cancelChat()`，不直接取消生成协程，避免原生还在跑就 close。

### 3.4 上下文预算

- 常量：`MAX_CONTEXT_TOKENS = 4096`（维持已验证配置）、`CHAT_MAX_OUTPUT_TOKENS = 1024`、
  每条消息最多 2 张图、上下文最多 2 张图、视觉预算按 280 tokens/张 + 余量 320 估算。
- 发送前：
  - 首次进入/切换会话/上一轮 `getTokenCount()` 接近上限时，重建会话；
  - 重建时按“从最新往旧”选择完整轮次（user+assistant），在 system prompt/输出预留/图片 token 之外
    能放下多少放多少；更早轮次不进入原生上下文，但数据库仍保留。
  - system prompt 追加“较早对话因本地上下文限制已省略”的提示，UI 显示上下文已裁剪。
- 取消/异常/上下文裁剪后的会话：`context_trimmed` 写入会话行；下次打开后首次发送再重建。
- 单条用户消息本身过大（即使不带历史也放不下）时拒绝发送并提示缩短，不把引擎打到上下文溢出。

## 4. 数据层（DB v8）

新表：

```sql
chat_conversations(
  id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  title TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  model TEXT NOT NULL,
  context_tokens INTEGER,
  context_trimmed INTEGER NOT NULL
)
chat_messages(
  id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  conversation_id INTEGER NOT NULL,
  role TEXT NOT NULL,          -- USER / ASSISTANT
  text TEXT NOT NULL,
  image_paths TEXT NOT NULL,   -- JSON 数组，空串表示无图
  created_at INTEGER NOT NULL,
  status TEXT NOT NULL,        -- COMPLETE / STREAMING / CANCELLED / ERROR
  token_count INTEGER,
  FOREIGN KEY(conversation_id) REFERENCES chat_conversations(id) ON DELETE CASCADE
)
```

- 索引：`chat_messages(conversation_id)`、`chat_conversations(updated_at)`。
- `AppDatabase` 升到 v8，`MIGRATION_7_8` 建表/索引；KSP 导出 `app/schemas/.../8.json`。
- 图片文件不再被任何消息引用时由 `ChatImageStore` 删除；删会话时处理全部关联图片。
- 流式过程中的中间文本用单个写协程每 ~700 ms 落库一次，结束时写最终文本/状态；进程意外死亡
  下次打开会话时把 `STREAMING` 标成 `CANCELLED`，UI 显示“已停止/中断”。

## 5. 图片管线

- `ActivityResultContracts.PickVisualMedia`（系统照片选择器）选图，不申请 `READ_MEDIA_IMAGES`。
- `ChatImageStore.import(uri)`（IO 线程）：
  1. 复制到 cache 临时文件（限制输入大小，防止异常大文件）；
  2. `BitmapFactory` 读边界 + `inSampleSize` 采样，`android.media.ExifInterface` 处理旋转；
  3. 等比缩放到最长边 ≤ 1024，JPEG quality 85 写入 `filesDir/chat_images/<uuid>.jpg`；
  4. 失败给出“无法读取图片”，不留半成品。
- 每轮最多 2 张；提交进 native 时用 `Content.ImageFile(path)`。
- 历史重建时只保留最近一组图片（最多 2 张），其余图片替换成 `[image omitted]` 文本占位；
  当前轮有图片时优先当前轮，旧图全部占位。
- 图片展示：自写 `LruCache` + `BitmapFactory` 异步加载（不引入 Coil），用于气泡缩略图、
  输入区待发送缩略图和全屏预览。

## 6. UI

- 入口：Inbox 顶部 `AI chat`。
- `ChatScreen`：
  - 顶部栏：返回、标题、历史抽屉、新对话；
  - 模型状态条/加载进度/失败重试/去模型页；
  - 消息列表：用户消息右对齐气泡 + 图片；助手消息左侧 AI 标记 + Markdown；底部复制/重生成；
  - 流式占位（空气泡“生成中…”）；
  - 底部圆角输入区：附件按钮、最多 6 行输入、发送/停止、待发送图片预览；
  - 底部小字：模型名 · 视觉支持状态 · 上下文使用量；
  - 抽屉：会话列表（标题 + 更新时间 + 删除）、新对话；生成中禁用切换；
  - 空状态：引导文案 + 示例提示词。
- 聊天页离开 `DisposableEffect` 时停止生成并关闭原生会话。
- 所有新 UI 文案进 `values/strings.xml` 与 `values-zh/strings.xml`。

## 7. 并发与状态机

- ViewModel 只读 `LlmState` / `modelCapabilities` / 会话列表 Flow；消息流按当前会话单独收集。
- 生成任务放 `appScope`，因为转屏/返回不应让原生回调失去清理；`onCleared`
  用 appScope 发起「取消 + join + close」清理。
- 生成中禁止：发送、切换/删除会话、重生成、附件；允许停止。
- 生成结束（成功/取消/异常）必须落最终助手文本和状态，清空 `streamingText`，恢复按钮状态。
- 自动加载模型失败时不卡输入：显示失败原因和重试按钮；无模型时引导去模型页。

## 8. 验收（需真机）

1. 选 `gemma-4-E4B-it.litertlm`，在聊天页问第一句中文 → 流式输出，模型名/上下文数字正确。
2. 同一会话连续追问“刚才第二点再说详细点” → 回答能引用上一轮内容（证明 Conversation 没重建）。
3. 发送一张含文字的图片并问“图里写了什么” → 识别内容；模型不支持视觉时图片按钮禁用。
4. 发两张图后继续文字追问 → 上下文仍在 4096 内，UI 显示上下文用量，必要时显示已裁剪提示。
5. 生成中点停止 → 已生成部分保留、状态显示已停止；再发送一句可继续对话（自动重建会话）。
6. 返回 Inbox 再回聊天页 → 历史还在；发送一句可续上（从 DB 重建上下文）。
7. 杀掉 App 重开 → 会话/消息/图片仍在；生成中的占位显示中断。
8. 删除会话 → 列表消失，`files/chat_images` 无残留；删除当前会话回到新对话。
9. 从 Gmail/探针返回后模型可正常加载，不出现“对话会话占用模型”卡死。
10. 确认设置里图片/聊天正文没有上传网络（本节点无任何新增网络权限）。

## 9. 风险与后续

| 风险 | 处理 |
|---|---|
| 视觉引擎初始化失败/GPU 不兼容 | 目标后端→CPU→纯文本逐级回退；失败原因显示在探针/聊天页 |
| 4096 上下文对多轮/图片偏紧 | 本轮先保守 + 自动裁剪提示；后续真机测量内存后评估 8192 |
| `initialMessages` 含历史图片重建失败 | 图片限制 2 张、旧图占位；异常时自动关闭并提示下一轮重试 |
| `cancelProcess` 后原生状态不一致 | 取消后一律关闭会话、下轮重建 |
| 大图内存/存储 | 压缩到 1024 边长、最多 2 张、LruCache 限额 |
| 第三方 Markdown 库依赖 | 不引入；自写轻量解析器，覆盖常用语法，表格/数学公式不支持 |
| 模型被其它功能占用 | 离开聊天页主动关闭；加载/工具会话对空闲聊天兜底关闭；生成中明确报忙 |

---
## 10. 实现落点（2026-12-27）

- **引擎/会话**：`core/llm/LocalLlm.kt`
  - `openChatSession` / `sendChatMessage` / `cancelChat` / `closeChatSession` / `modelCapabilities`；
  - 加载时读取 `ModelInfo.inputModalities()`，按「目标后端+视觉 → CPU+视觉 → CPU 纯文本」回退；
  - 0.20.1 用 `sendMessageAsync(Message, MessageCallback)`（AAR 没有主分支文档里的 `sendMessageStream`）；
  - 聊天流用 `CompletableDeferred` 等终端回调；取消/异常后关闭会话，下轮重建；
  - `cancelChat` 只在 `chatInferenceActive` 时发 `cancelProcess`，避免迟到的停止把已完成的会话标脏；
    停止后 20 秒仍无 `onDone/onError` 会放弃等待、标记取消并关闭会话释放全局 gate（用户停止/离开页都有该兜底）；
  - 模型被释放后回到聊天页（含释放尚未完成的竞态）会自动重新加载；Idle 且有已选模型时模型栏提供“重试”。
- **数据**：`data/db/ChatEntities.kt`、`ChatDao.kt`、`AppDatabase` v8（`MIGRATION_7_8`）、`data/chat/ChatRepository.kt`、`ChatImageStore.kt`；
  - user + assistant 占位用 `database.withTransaction` 写；删会话/删消息时不引用外部图片。
- **领域**：`domain/chat/` 的 `ChatContextPlanner`、`ChatTitle`、`ChatPrompt`、`MarkdownParser` 及单测。
- **界面**：`ui/chat/ChatScreen.kt`、`ChatViewModel.kt`、`MarkdownContent.kt`、`ChatImages.kt`、`ChatIcons.kt`；
  - Inbox 顶部加「AI 对话」入口；`MainActivity` 支持「聊天 → 模型页 → 返回聊天」。
- **探针**：模型卡增加 `Vision` 状态；fallback 文案从 GPU 专用改为通用降级文案。
- **验证命令**：
  ```bash
  XDG_DATA_HOME="$PWD/build/xdg-data" \
  GRADLE_USER_HOME="$PWD/.gradle-home" ANDROID_USER_HOME="$PWD/.android-home" \
    ./gradlew clean :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --no-daemon
  ```
  当前通过；未引入新依赖。

**真机未验证的点（优先看）**：图片问答质量、视觉引擎在 GPU/CPU 的加载与内存、面板反转布局的滚动体验、停止/重建后原生状态、与 Gmail/探针互抢后的恢复、4096 上下文裁剪提示的实际触发时机。
