package com.hawkfranklin.aura.hotspot

import com.google.gson.*
import java.util.UUID

class ApiError(val status: Int, val code: String) : Exception(code) {
  fun payload() = mapOf("error" to mapOf("code" to code, "message" to code.replace('_', ' ')))
}

data class Prompt(
  val input: String,
  val system: String?,
  val stream: Boolean,
  val chatId: String?,
) {
  companion object {
    private fun JsonObject.string(key: String): String {
      val field = get(key)
      if (
        field == null ||
          !field.isJsonPrimitive ||
          !field.asJsonPrimitive.isString ||
          field.asString.isBlank()
      )
        throw ApiError(400, "invalid_text")
      return field.asString
    }

    fun parse(body: ByteArray, id: String, chat: Boolean): Prompt {
      try {
        val json =
          JsonParser.parseString(body.decodeToString(throwOnInvalidSequence = true)).asJsonObject
        val allowed =
          if (chat) setOf("model", "input", "chat") else setOf("model", "messages", "stream")
        if (!allowed.containsAll(json.keySet())) throw ApiError(400, "unsupported_parameter")
        if (json.string("model") != id) throw ApiError(404, "model_unavailable")
        if (chat) {
          val handle = json.string("chat")
          if (!handle.matches(Regex("[a-zA-Z0-9_-]{20,80}"))) throw ApiError(400, "invalid_chat")
          return Prompt(json.string("input"), null, true, handle)
        }
        val stream =
          json.get("stream")?.let {
            if (!it.asJsonPrimitive.isBoolean) throw ApiError(400, "invalid_stream")
            it.asBoolean
          } ?: false
        val messages = json.getAsJsonArray("messages")
        if (messages.size() !in 1..2) throw ApiError(400, "expected_one_user_turn")
        fun read(index: Int, role: String): String {
          val message = messages[index].asJsonObject
          if (message.keySet() != setOf("role", "content") || message.string("role") != role)
            throw ApiError(400, "expected_one_user_turn")
          return message.string("content")
        }
        return Prompt(
          read(messages.size() - 1, "user"),
          if (messages.size() == 2) read(0, "system") else null,
          stream,
          null,
        )
      } catch (e: ApiError) {
        throw e
      } catch (_: Exception) {
        throw ApiError(400, "invalid_request")
      }
    }
  }
}

class Completion(private val model: String) {
  private val id = "chatcmpl-" + UUID.randomUUID()
  private val created = System.currentTimeMillis() / 1000

  private fun payload(stream: Boolean, fields: Map<String, String>, reason: String?) =
    mapOf(
      "id" to id,
      "created" to created,
      "model" to model,
      "object" to if (stream) "chat.completion.chunk" else "chat.completion",
      "choices" to
        listOf(
          mapOf(
            "index" to 0,
            (if (stream) "delta" else "message") to fields,
            "finish_reason" to reason,
          )
        ),
    )

  fun start() = payload(true, mapOf("role" to "assistant"), null)

  fun delta(text: String) = payload(true, mapOf("content" to text), null)

  fun end(reason: String) = payload(true, emptyMap(), reason)

  fun response(text: String, reason: String) =
    payload(false, mapOf("role" to "assistant", "content" to text), reason)
}
