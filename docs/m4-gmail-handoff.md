# M4 Gmail 交接卡片

> 面向：仓库所有者（人工操作）。Agent 已完成 M4 代码、构建、单测和 lint；下面这些步骤需要
> Google 账号、同意屏、真机点击，按 `AGENTS.md` 的约定交给你。

---

## 1. 为什么需要你

Gmail OAuth 的 Android client 只能由账号持有人在 Google Cloud Console 里创建，并且绑定
**包名 + 签名 SHA-1**；登录同意屏、测试账号授权和真机 UI 验收也只能人来点。Agent 不碰账号、
不点同意屏、不判断屏幕上的内容。

**M4 不需要下载新模型。** 现有 `gemma-4-E4B-it.litertlm`（K70 Pro 上已加载过）足够；
Gmail 的同步/读信不依赖模型，只有「生成回复/写新邮件」需要模型。模型下载与切换属于 M6。

---

## 2. 你要做的事

### 2.1 建 Google Cloud OAuth client

1. 打开 <https://console.cloud.google.com/>，新建或选择一个项目（例如 `LocalAgent`）。
2. **APIs & Services → Library**，搜索 **Gmail API**，点 **Enable**。
3. **APIs & Services → OAuth consent screen**：
   - User type 选 **External**（个人 Gmail；Workspace 账号可选 Internal）。
   - 填 App name（`LocalAgent`）、support email、developer contact，保存。
   - Publishing status 保持 **Testing**；在 **Test users** 里加入你要登录的 Gmail 账号。
   - Scopes 不用手动加也可以，App 请求时会带 `gmail.readonly` + `gmail.compose`。
4. **APIs & Services → Credentials → Create credentials → OAuth client ID**：
   - Application type：**Android**
   - Name：`LocalAgent debug`
   - Package name：`com.yty.localagent`
   - SHA-1 certificate fingerprint：用下面命令从**本项目构建用的 debug keystore** 取：

```bash
cd /home/yty/agent_projects/LocalAgentApp
keytool -list -v \
  -keystore .android-home/debug.keystore \
  -alias androiddebugkey -storepass android -keypass android \
  | grep -E "SHA1|SHA-1"
```

当前这份 keystore 的 SHA-1 是：

```
66:85:41:9F:F0:2E:52:EE:74:91:AC:C0:97:CC:82:82:62:10:8E:A7
```

> 如果你改用 Android Studio 或直接 `./gradlew`（没有 `ANDROID_USER_HOME` 覆盖），
> 用的是 `~/.android/debug.keystore`，SHA-1 是
> `A6:C0:D1:7A:E7:CD:D7:B6:A1:53:2A:44:7E:84:68:51:9A:5A:4D:67`。
> **一个 Android OAuth client 只能绑一个 SHA-1**；请统一用本文档的构建命令，或给另一个
> SHA-1 另建一个 client（App 里只能配一个 client ID）。

5. 创建后复制 **Client ID**（形如 `1234567890-abc.apps.googleusercontent.com`）。它不是密钥，
   可以直接贴给 Agent 或写进 `local.properties`。

### 2.2 把 client ID 注入构建

```bash
cd /home/yty/agent_projects/LocalAgentApp
printf '\ngmail.clientId=你的_CLIENT_ID.apps.googleusercontent.com\n' >> local.properties
```

确认只多了一行、`sdk.dir` 还在：

```bash
tail -3 local.properties
```

### 2.3 重新构建并安装

```bash
cd /home/yty/agent_projects/LocalAgentApp
GRADLE_USER_HOME="$PWD/.gradle-home" ANDROID_USER_HOME="$PWD/.android-home" \
  ./gradlew :app:assembleDebug --no-daemon
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

安装前可以核对 APK 签名 SHA-1 是否与客户端一致：

```bash
APKSIGNER=$(ls -d ~/Android/Sdk/build-tools/* | tail -1)/apksigner
"$APKSIGNER" verify --print-certs app/build/outputs/apk/debug/app-debug.apk | grep -i "SHA-1"
```

### 2.4 真机登录与验收

1. 打开 App → 收件箱右上角 **Email** → **Account** → **Sign in with Google**。
2. 选择测试账号 → 若出现「Google hasn't verified this app」，点 **Advanced → Go to LocalAgent
   (unsafe)** → 勾选两个 Gmail 权限 → 允许。
3. 回到 **Unread**，点 **Sync unread**。
4. 打开一封中文邮件，确认主题/发件人/正文不是乱码。
5. 在详情页生成一条回复（可留空要求，或写「说收到，周五处理」），改一改，点 **Send reply**，
   在确认框核对完整地址后发送。
6. 切到 **Compose**，输入：`给张伟写封邮件，说周四的会议改到周五上午`。
   - 确认候选收件人（没有候选就手输完整邮箱）；
   - 检查主题/正文，必要时点 **Regenerate** 或直接编辑；
   - **Send**，在确认框核对完整地址、主题、正文后发送。
7. 检查「待回复」列表：打开一封邮件（此时它会变已读）后返回列表，它仍应留在列表里；在 App 里回复发送后它才消失；如果你在 Gmail 网页里回复了某封邮件，回到 App 点同步后它也应消失。
8. 检查生成的邮件版式是否统一：
   - 开头「你好<收件人>，」；
   - 中间正文；
   - 结尾「此致敬礼，」+ 署名。
   若署名是邮箱前缀或不对，到 **Account → 邮件署名** 改成你的名字并点「保存署名」，再重新生成。
9. 到 Gmail（网页或手机 App）确认：回复是否在同一会话、新邮件收件人/主题/正文是否正确。
10. 撤销授权测试重登：<https://myaccount.google.com/permissions> 里移除 LocalAgent 的访问，
   回 App 点 **Sync unread**，应看到「登录已失效 / 重新登录」，点按钮能重新走同意屏。

---

## 3. 怎么算成功

- Account 页显示 `Connected as <你的邮箱>`。
- Unread 页同步出 ≤20 封最近 3 天的未读，主题/发件人中文正常，正文可读（HTML 邮件已转纯文本）。
- 回复发出后，Gmail 里它属于**原会话**（不是新会话），主题是 `Re: ...`。
- Compose 一句话能走到「候选确认 → 草稿 → 确认发送」，Gmail 里收件人/主题/正文与确认框一致。
- 生成的邮件版式统一：`你好<收件人>，` → 正文 → `此致敬礼，` → 署名；模型自带的称呼/落款不会重复。
- 撤销授权后，App 不崩，显示需要重新登录，并能重新授权。
- 现有短信 M1–M3 功能不受影响（收件箱、摘要、回复短信仍可用）。

---

## 4. 失败怎么办

| 现象 | 可能原因 | 处理 |
|---|---|---|
| `Error 400: redirect_uri_mismatch` | client 不是 Android 类型，或包名/SHA-1 不匹配 | 重建 Android client；核对包名 `com.yty.localagent` 和实际安装 APK 的 SHA-1 |
| `invalid_client` / `OAuth client was not found` | client ID 拼错，或 APK 用的是另一个签名 | 核对 `local.properties` 与 BuildConfig；用 §2.3 命令重新装 |
| `Access blocked: This app's request is invalid` | 同意屏没配完 / 测试账号没加 | OAuth consent screen 补 Test users；状态保持 Testing |
| `Gmail API has not been used in project ...` / 403 | Gmail API 没启用 | Cloud Console → Library → Gmail API → Enable |
| 登录成功但同步报 401 | access token 失效或 client 变更后旧 token 残留 | Account → Sign out，再重新登录 |
| `invalid_grant` | Testing 模式 refresh token 7 天过期或被撤销 | 重新登录即可；每周可能一次 |
| 同步列表为空 | 没有最近 3 天未读，或全是已读 | 用另一个账号发一封未读邮件再同步 |
| 生成草稿报「请先加载模型」 | 模型未加载 | 先到 Model probe 页加载现有模型 |
| 发信 403 `insufficientPermissions` | 同意时没勾选 Gmail 权限 | 撤销授权后重新登录并勾选两个权限 |
| 已读邮件还是不在待回复列表 | 同步窗口外（最近 7 天/最多 20 个线程）或列表尚未同步 | 点「同步收件箱」；看 Account 登录状态；旧邮件需要重新出现在收件箱窗口内或依赖已有缓存 |
| 回复过了仍在待回复 | 回复是在旧版本/别处发送但尚未同步线程，或同步失败 | 点同步；确认线程里有 SENT 邮件；仍不对就回报邮件时间线 |

---

## 5. 需要回报

- 登录后 Account 页的 **Connected as** 一行（邮箱可打码）。
- `Sync unread` 的结果行（未读/拉取/新增数量）。
- 任选一封中文邮件的详情截图（正文可打码，重点看主题/正文是否乱码）。
- Compose 生成的收件人候选、主题、正文截图；以及 Gmail 侧收到的新邮件截图（地址可打码）。
- 回复是否进了原会话（看 Gmail 里的会话分组）。
- 撤销授权后的 App 状态截图/文字。
- 任何报错的原文（**不要贴真实邮件正文**，错误码和界面文案就够）。

---

## 6. 我这边不动

你操作期间 Agent 不改：

- `app/src/**`、`app/build.gradle.kts`、`gradle/**`
- `local.properties`（由你写入 client ID）
- `docs/litert-agent-plan.md` 的 M4 状态（等你回报后再更新）

Agent 只会在你回报后改计划书、修 bug、重新构建。若需要 Agent 直接写入 client ID 并构建，
把 client ID 贴过来即可（它不是密钥）。
