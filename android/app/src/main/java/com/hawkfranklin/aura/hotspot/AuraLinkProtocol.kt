package com.hawkfranklin.aura.hotspot

import java.net.URI
import java.net.URLDecoder

const val DEFAULT_SIGNAL_URL = "wss://aura-link-signaling.vatsal1804.workers.dev"
const val AURA_LINK_CHANNEL_LABEL = "aura-chat-v1"
const val AURA_LINK_PROTOCOL_VERSION = 1

data class LinkTarget(
  val sessionId: String? = null,
  val pairSecret: String? = null,
  val pairCode: String? = null,
  val signalUrl: String = DEFAULT_SIGNAL_URL,
) {
  companion object {
    /** Parses `aura-link://pair?v=1&s=<sessionId>&k=<pairSecret>[&sig=<signalUrl>]` or a 6-char code. */
    fun parse(raw: String, fallbackSignalUrl: String = DEFAULT_SIGNAL_URL): LinkTarget? {
      val trimmed = raw.trim()
      if (trimmed.startsWith("aura-link://", ignoreCase = true)) {
        return runCatching {
            val uri = URI(trimmed)
            if (uri.host != "pair") return null
            val params =
              (uri.rawQuery ?: "")
                .split("&")
                .mapNotNull { entry ->
                  val idx = entry.indexOf('=')
                  if (idx <= 0) null
                  else
                    URLDecoder.decode(entry.substring(0, idx), "UTF-8") to
                      URLDecoder.decode(entry.substring(idx + 1), "UTF-8")
                }
                .toMap()
            val sessionId = params["s"]?.takeIf { it.isNotBlank() } ?: return null
            val pairSecret = params["k"]?.takeIf { it.isNotBlank() } ?: return null
            val signal = params["sig"]?.takeIf { it.startsWith("wss://") || it.startsWith("ws://") }
              ?: fallbackSignalUrl
            LinkTarget(sessionId = sessionId, pairSecret = pairSecret, signalUrl = signal)
          }
          .getOrNull()
      }

      val normalizedCode = trimmed.uppercase().replace(Regex("[^A-Z0-9]"), "")
      if (normalizedCode.length == 6) {
        return LinkTarget(pairCode = normalizedCode, signalUrl = fallbackSignalUrl)
      }
      return null
    }
  }
}
