# LocalAgentApp

Android 端侧 AI 助理：本地 LiteRT-LM 模型读短信（后续 Gmail），做会话摘要、分类和可直接发送的回复草稿。所有推理在设备上完成，短信正文只存本地。

## 当前进度

**M0–M3 已完成，M4 Gmail 未开始。** 详细的验收记录、决策和坑都在 [docs/litert-agent-plan.md](docs/litert-agent-plan.md) §0 和 §5。

| 阶段 | 状态 | 内容 |
|---|---|---|
| M0 | ✅ | LiteRT-LM 0.20.1 / Kotlin 2.4.21、模型导入、GPU/CPU 探针 |
| M1 | ✅ | READ_SMS、Room、历史短信 + 已发送、按需同步、无后台监听 |
| M2 | ✅ | 按会话摘要、只处理未回复会话、分类/紧急度、摘要缓存 |
| M3 | ✅ 核心闭环 | 三语气回复、可编辑、按指令改写、确认发送、分段 + sent 回执 |
| M4 | ⏳ | Gmail OAuth、未读同步、MIME、回复/新邮件起草 |

M3 的回复 prompt 刚重构为「场景 few-shot + 同 thread 历史参考」，短语气和场景示例还需要最后一轮真机体验复测。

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
  data/db/           Room（messages / thread_summaries / send_log，DB v5）
  domain/summary/    会话聚合、摘要 prompt/解析/规则兜底
  domain/reply/      回复 prompt、场景/历史选择、短回复 guard、发送用例
  ui/inbox/          收件箱、摘要卡片、权限向导
  ui/reply/          语气选择、草稿编辑、模型修改、确认发送
```

## 文档

- [实现计划与进度快照](docs/litert-agent-plan.md)
- [工作约定与已知坑](AGENTS.md)

## 已知限制

- 实时短信监听未开启；进入收件箱/回复页时按需拉取，可能有一小段延迟。
- 发送只有 `sent` 回执，没有 delivery receipt；回执异常时状态可能停在「正在发送」。
- 回复草稿只在 ViewModel 内存中，进程被杀会丢；已发送正文保存在 `send_log`。
- 双卡默认用系统默认订阅，暂未做 SIM 选择。
- 模型下载/切换管理在 M6；当前需手动导入。
