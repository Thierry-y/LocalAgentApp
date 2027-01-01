package com.yty.localagent

import android.app.Application
import android.content.Context
import com.yty.localagent.core.llm.LocalLlm
import com.yty.localagent.core.llm.ModelStore
import com.yty.localagent.core.settings.AppSettingsStore
import com.yty.localagent.data.chat.ChatImageStore
import com.yty.localagent.data.chat.ChatRepository
import com.yty.localagent.data.db.AppDatabase
import com.yty.localagent.data.db.SendLogRepository
import com.yty.localagent.data.db.ThreadSummaryRepository
import com.yty.localagent.data.gmail.GmailApi
import com.yty.localagent.data.gmail.GmailAuthManager
import com.yty.localagent.data.gmail.GmailCredentialStore
import com.yty.localagent.data.gmail.GmailRepository
import com.yty.localagent.data.gmail.RecipientRepository
import com.yty.localagent.data.qq.QqBotStatusStore
import com.yty.localagent.data.qq.QqCredentialStore
import com.yty.localagent.data.qq.QqRepository
import com.yty.localagent.data.qq.QqSettingsStore
import com.yty.localagent.data.sms.SmsReader
import com.yty.localagent.data.sms.SmsRepository
import com.yty.localagent.data.sms.SmsSender
import com.yty.localagent.domain.mail.ComposeEmailUseCase
import com.yty.localagent.domain.mail.agent.ComposeEmailAgentDraftGenerator
import com.yty.localagent.domain.mail.agent.EmailAgentPromptBuilder
import com.yty.localagent.domain.mail.agent.EmailReplyAgentUseCase
import com.yty.localagent.domain.mail.agent.LocalLlmEmailAgentSessionFactory
import com.yty.localagent.domain.reply.DraftReplyUseCase
import com.yty.localagent.domain.summary.SummarizeUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 手写依赖容器。计划书明确不用 Hilt：它的注解处理器读不了 litertlm 的 Kotlin 2.4 metadata。
 * 后面加 Room / Gmail 时继续往这里挂，保持单一构造点。
 */
class AppContainer(context: Context) {
    /**
     * 进程级 scope：推理任务不能挂在 Activity/ViewModel 上，否则转屏或退出会把
     * 正在流式输出的 Conversation 扔下不管，close 就会和原生回调打架。
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** 外观与模型加载设置（主题、后端、上下文长度）。 */
    val appSettings = AppSettingsStore(context)
    val modelStore = ModelStore(context)
    val localLlm = LocalLlm(context, appSettings)

    val database = AppDatabase.build(context)

    // M6：多模态对话。聊天表独立，不混短信/Gmail。
    val chatImageStore = ChatImageStore(context)
    val chatRepository = ChatRepository(database, chatImageStore)

    // M7 QQ 机器人：消息表独立；图片复用 chat_images，AppSecret 只走 Keystore。
    val qqSettings = QqSettingsStore(context)
    val qqCredentials = QqCredentialStore(context)
    val qqRepository = QqRepository(database, chatImageStore)
    val qqStatus = QqBotStatusStore()

    val smsReader = SmsReader(context)
    val smsRepository = SmsRepository(database.messageDao(), smsReader)
    val threadSummaryRepository = ThreadSummaryRepository(database.threadSummaryDao())
    val summarizeUseCase = SummarizeUseCase(localLlm, threadSummaryRepository)
    val sendLogRepository = SendLogRepository(database.sendLogDao())
    val smsSender = SmsSender(context, sendLogRepository)
    val draftReplyUseCase = DraftReplyUseCase(localLlm)

    // M4：Gmail。token 存 Keystore 加密的 SharedPreferences，明文邮件正文只进 Room。
    val gmailCredentials = GmailCredentialStore(context)
    val gmailAuth = GmailAuthManager(context)
    val gmailApi = GmailApi()
    val gmailRepository = GmailRepository(
        auth = gmailAuth,
        api = gmailApi,
        dao = database.gmailMessageDao(),
        credentials = gmailCredentials,
    )
    val recipientRepository = RecipientRepository(
        recipientDao = database.recipientDao(),
        gmailDao = database.gmailMessageDao(),
        messageDao = database.messageDao(),
    )
    val composeEmailUseCase = ComposeEmailUseCase(localLlm)
    val emailAgentPromptBuilder = EmailAgentPromptBuilder()
    val emailReplyAgentUseCase = EmailReplyAgentUseCase(
        sessionFactory = LocalLlmEmailAgentSessionFactory(localLlm, emailAgentPromptBuilder),
        draftGenerator = ComposeEmailAgentDraftGenerator(composeEmailUseCase, localLlm),
        promptBuilder = emailAgentPromptBuilder,
    )
}

class LocalAgentApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
