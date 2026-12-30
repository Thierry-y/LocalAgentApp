package com.yty.localagent.data.qq

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser

sealed interface QqGatewayFrame {
    data class Hello(val heartbeatIntervalMs: Long) : QqGatewayFrame
    data class Dispatch(
        val eventName: String,
        val sequence: Long?,
        val data: JsonElement,
    ) : QqGatewayFrame

    data object Heartbeat : QqGatewayFrame
    data object HeartbeatAck : QqGatewayFrame
    data class Reconnect(val sequence: Long?) : QqGatewayFrame
    data class InvalidSession(val resumable: Boolean?) : QqGatewayFrame
    data class Unknown(val op: Int) : QqGatewayFrame
}

/**
 * QQ 网关 payload 只解析壳；事件内容由 [QqInboundEventParser] 处理。
 * 不用 Gson 反射映射整个协议，避免平台加字段时整包解析失败。
 */
object QqGatewayParser {
    private const val OP_DISPATCH = 0
    private const val OP_HEARTBEAT = 1
    private const val OP_HELLO = 10
    private const val OP_HEARTBEAT_ACK = 11
    private const val OP_RECONNECT = 7
    private const val OP_INVALID_SESSION = 9
    private const val DEFAULT_HEARTBEAT_MS = 45_000L

    fun parseFrame(raw: String): QqGatewayFrame {
        val root = runCatching {
            JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull() ?: return QqGatewayFrame.Unknown(-1)
        val op = root.intOrNull("op") ?: return QqGatewayFrame.Unknown(-1)
        val data = root.get("d") ?: JsonNull.INSTANCE
        val sequence = root.string("s")?.toLongOrNull()
        return when (op) {
            OP_HELLO -> {
                val interval = (data as? JsonObject)?.string("heartbeat_interval")?.toLongOrNull()
                QqGatewayFrame.Hello(interval?.takeIf { it > 0 } ?: DEFAULT_HEARTBEAT_MS)
            }
            OP_DISPATCH -> {
                val name = root.string("t")?.takeIf { it.isNotBlank() }
                    ?: return QqGatewayFrame.Unknown(op)
                QqGatewayFrame.Dispatch(eventName = name, sequence = sequence, data = data)
            }
            OP_HEARTBEAT -> QqGatewayFrame.Heartbeat
            OP_HEARTBEAT_ACK -> QqGatewayFrame.HeartbeatAck
            OP_RECONNECT -> QqGatewayFrame.Reconnect(sequence)
            OP_INVALID_SESSION -> {
                val resumable = when {
                    data.isJsonObject -> data.asJsonObject.get("resumable")
                        ?.takeIf { it.isJsonPrimitive }
                        ?.asBoolean
                    data.isJsonPrimitive && data.asJsonPrimitive.isBoolean -> data.asBoolean
                    else -> null
                }
                QqGatewayFrame.InvalidSession(resumable)
            }
            else -> QqGatewayFrame.Unknown(op)
        }
    }

    private fun JsonObject.string(name: String): String? {
        val value = get(name) ?: return null
        return if (value.isJsonPrimitive) value.asString else null
    }

    private fun JsonObject.intOrNull(name: String): Int? = string(name)?.toIntOrNull()
}
