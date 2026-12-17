package com.yty.localagent.domain.mail.agent

import com.google.ai.edge.litertlm.OpenApiTool

object EmailAgentToolNames {
    const val SEARCH_MAIL = "search_mail"
    const val GET_THREAD = "get_thread"
    const val GET_MAIL = "get_mail"
    const val ASK_USER = "ask_user"
}

/**
 * 只注册 schema；执行由 [GmailEmailAgentToolbox] 按 name 手动分派。
 * automaticToolCalling=false 时 SDK 不会调用 OpenApiTool.execute，所以这里只做占位。
 */
class SearchMailTool : OpenApiTool {
    override fun getToolDescriptionJsonString(): String =
        """
        {
          "name": "search_mail",
          "description": "Search the user's Gmail mailbox, including sent mail. Use ONLY when facts are missing from the current email/thread, for example historical quotes or earlier progress. Returns up to 5 emails with id, thread_id, sender, subject, date and a short snippet. This tool never accesses SMS.",
          "parameters": {
            "type": "object",
            "properties": {
              "query": {
                "type": "string",
                "description": "Keywords for subject/body, e.g. 报价 or 周五. Optional."
              },
              "from": {
                "type": "string",
                "description": "Sender name or email address. Optional."
              },
              "subject": {
                "type": "string",
                "description": "Words that should appear in the subject. Optional."
              },
              "after": {
                "type": "string",
                "description": "Earliest date, YYYY-MM-DD. Optional."
              },
              "before": {
                "type": "string",
                "description": "Latest date, YYYY-MM-DD. Optional."
              },
              "limit": {
                "type": "integer",
                "description": "Maximum results, 1-5. Default 5."
              }
            }
          }
        }
        """.trimIndent()

    override fun execute(paramsJsonString: String): String = manualOnly()
}

class GetThreadTool : OpenApiTool {
    override fun getToolDescriptionJsonString(): String =
        """
        {
          "name": "get_thread",
          "description": "Get recent messages from one Gmail thread. Use when the current email references a thread whose earlier messages are not in context. Returns sender, subject, date and a truncated body for each message. This tool never accesses SMS.",
          "parameters": {
            "type": "object",
            "properties": {
              "thread_id": {
                "type": "string",
                "description": "The Gmail thread id, e.g. from a search result."
              },
              "limit": {
                "type": "integer",
                "description": "Maximum messages, 1-5. Default 3."
              }
            },
            "required": ["thread_id"]
          }
        }
        """.trimIndent()

    override fun execute(paramsJsonString: String): String = manualOnly()
}

class GetMailTool : OpenApiTool {
    override fun getToolDescriptionJsonString(): String =
        """
        {
          "name": "get_mail",
          "description": "Read one Gmail message by id. Use after search_mail when the snippet is not enough. Returns sender, subject, date and a truncated body. This tool never accesses SMS.",
          "parameters": {
            "type": "object",
            "properties": {
              "id": {
                "type": "string",
                "description": "The Gmail message id."
              }
            },
            "required": ["id"]
          }
        }
        """.trimIndent()

    override fun execute(paramsJsonString: String): String = manualOnly()
}

class AskUserTool : OpenApiTool {
    override fun getToolDescriptionJsonString(): String =
        """
        {
          "name": "ask_user",
          "description": "Ask the user for missing information or clarification when Gmail tools cannot answer and the fact is essential. Ask one short question; optionally provide up to 3 short suggested answers. The user may also decline and let you continue.",
          "parameters": {
            "type": "object",
            "properties": {
              "question": {
                "type": "string",
                "description": "One concise question in Chinese. Do not ask for information already present in the email or thread."
              },
              "suggestions": {
                "type": "array",
                "items": {"type": "string"},
                "description": "Up to 3 short optional suggested answers."
              }
            },
            "required": ["question"]
          }
        }
        """.trimIndent()

    override fun execute(paramsJsonString: String): String = manualOnly()
}

fun emailAgentToolDefinitions(): List<OpenApiTool> = listOf(
    SearchMailTool(),
    GetThreadTool(),
    GetMailTool(),
    AskUserTool(),
)

private fun manualOnly(): String = "{\"error\":\"manual tool execution\"}"
