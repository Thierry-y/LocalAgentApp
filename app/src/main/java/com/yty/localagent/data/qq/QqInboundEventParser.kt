package com.yty.localagent.data.qq

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.yty.localagent.domain.qq.QqScene

data class QqAttachment(
    val url: String,
    val contentType: String,
    val filename: String?,
    val sizeBytes: Long?,
)

data class QqInboundEvent(
    val scene: QqScene,
    val messageId: String,
    val targetOpenId: String,
    val senderOpenId: String?,
    val senderNickname: String?,
    val text: String,
    val images: List<QqAttachment>,
    val hasUnsupportedAttachments: Boolean,
    val messageType: Int?,
    val fromBot: Boolean,
)

/**
 * 只接群 @ 和单聊事件。群全量模式（GROUP_MESSAGE_CREATE）即使因为群主授权被推送，
 * 这里也返回 null；安全边界放在解析层，不依赖上层记得过滤。
 */
object QqInboundEventParser {
    const val EVENT_GROUP_AT = "GROUP_AT_MESSAGE_CREATE"
    const val EVENT_C2C = "C2C_MESSAGE_CREATE"
    private const val MESSAGE_TYPE_NUDGE = 104

    fun parse(eventName: String, data: JsonElement): QqInboundEvent? {
        val root = data as? JsonObject ?: return null
        val id = root.string("id")?.takeIf { it.isNotBlank() } ?: return null
        val author = root.obj("author") ?: return null
        val messageType = root.intOrNull("message_type")
        if (messageType == MESSAGE_TYPE_NUDGE) return null

        val scene: QqScene
        val target: String
        val senderOpenId: String?
        val nickname: String?
        when (eventName) {
            EVENT_GROUP_AT -> {
                scene = QqScene.GROUP
                target = root.string("group_openid")?.takeIf { it.isNotBlank() } ?: return null
                senderOpenId = author.string("member_openid") ?: author.string("id")
                nickname = author.string("member_nickname")
                    ?: author.string("username")?.takeIf { it.isNotBlank() }
            }
            EVENT_C2C -> {
                scene = QqScene.C2C
                target = author.string("user_openid")?.takeIf { it.isNotBlank() }
                    ?: author.string("id")?.takeIf { it.isNotBlank() }
                    ?: return null
                senderOpenId = target
                nickname = author.string("username")?.takeIf { it.isNotBlank() }
            }
            else -> return null
        }

        val images = ArrayList<QqAttachment>()
        var unsupported = false
        root.arr("attachments")?.forEach { element ->
            val attachment = element as? JsonObject ?: return@forEach
            val contentType = attachment.string("content_type").orEmpty()
            val url = attachment.string("url").orEmpty()
            val filename = attachment.string("filename")?.takeIf { it.isNotBlank() }
            val size = attachment.string("size")?.toLongOrNull()
            if (contentType.startsWith("image/", ignoreCase = true) &&
                url.startsWith("https://")
            ) {
                images += QqAttachment(url, contentType, filename, size)
            } else {
                unsupported = true
            }
        }

        return QqInboundEvent(
            scene = scene,
            messageId = id,
            targetOpenId = target,
            senderOpenId = senderOpenId,
            senderNickname = nickname,
            text = root.string("content")?.trim().orEmpty(),
            images = images,
            hasUnsupportedAttachments = unsupported,
            messageType = messageType,
            fromBot = author.string("bot")?.toBooleanStrictOrNull() ?: false,
        )
    }

    private fun JsonObject.string(name: String): String? {
        val value = get(name) ?: return null
        return if (value.isJsonPrimitive) value.asString else null
    }

    private fun JsonObject.intOrNull(name: String): Int? = string(name)?.toIntOrNull()

    private fun JsonObject.obj(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(name: String) =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray
}
