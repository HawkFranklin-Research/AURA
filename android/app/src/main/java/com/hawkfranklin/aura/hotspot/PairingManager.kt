package com.hawkfranklin.aura.hotspot

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

private val random = SecureRandom()

fun secret() =
  Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())

data class Approval(val code: String, val peer: String, val id: String = secret())

class PairingManager(
  private val now: () -> Long,
  private val changed: (Approval?, String?) -> Unit,
) {
  private val expires = now() + 120_000
  private var pending: Approval? = null
  private var pollHash: ByteArray? = null
  private var accepted = false
  private var sessionHash: ByteArray? = null
  private var peerIp: String? = null
  private var attempts = 0
  private var lastAttempt = -5000L
  private var closed = false

  @Synchronized fun expired() = sessionHash == null && now() >= expires

  @Synchronized
  fun begin(ip: String): Map<String, String> {
    if (
      closed ||
        expired() ||
        pending != null ||
        sessionHash != null ||
        now() - lastAttempt < 2000 ||
        attempts >= 5
    )
      throw ApiError(429, "pairing_unavailable")
    lastAttempt = now()
    attempts++
    val request = Approval(random.nextInt(1_000_000).toString().padStart(6, '0'), ip)
    val poll = secret()
    pollHash = digest(poll)
    pending = request
    changed(request, null)
    return mapOf("code" to request.code, "poll" to poll)
  }

  @Synchronized
  fun decide(id: String, allow: Boolean) {
    if (closed || pending?.id != id || expired() || accepted) return
    accepted = allow
    if (!allow) {
      pending = null
      pollHash = null
    }
    changed(null, null)
  }

  @Synchronized
  fun poll(ip: String, key: String): Map<String, String> {
    if (closed || expired() || pending?.peer != ip || !MessageDigest.isEqual(pollHash, digest(key)))
      throw ApiError(401, "pairing_rejected")
    if (!accepted) return mapOf("status" to "waiting")
    val bearer = secret()
    sessionHash = digest(bearer)
    peerIp = ip
    pending = null
    pollHash = null
    changed(null, ip)
    return mapOf("token" to bearer)
  }

  @Synchronized
  fun authorized(ip: String, key: String) =
    !closed && peerIp == ip && MessageDigest.isEqual(sessionHash, digest(key))

  @Synchronized
  fun revoke() {
    closed = true
    sessionHash = null
    pollHash = null
    pending = null
    peerIp = null
  }
}
