package com.hawkfranklin.aura.hotspot

import android.os.SystemClock
import com.google.gson.GsonBuilder
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

internal val jsonCodec = GsonBuilder().serializeNulls().create()

interface ReplySink {
  fun json(status: Int, data: Any)
  fun event(data: Any)
  fun ping()
  fun done()
}

class Reply(private val stream: OutputStream) : ReplySink {
  private var started = false
  private var events = false

  private fun write(data: String) {
    stream.write(data.toByteArray())
    stream.flush()
  }

  private fun begin(status: Int, type: String) {
    check(!started)
    started = true
    val extra = if (status == 429) "Retry-After: 3\r\n" else ""
    val label = if (status == 200) "OK" else "Error"
    write(
      "HTTP/1.1 $status $label\r\nContent-Type: $type\r\nCache-Control: no-store\r\nConnection: close\r\n$extra\r\n"
    )
  }

  override fun json(status: Int, data: Any) {
    begin(status, "application/json")
    write(jsonCodec.toJson(data))
  }

  override fun event(data: Any) {
    if (!started) {
      begin(200, "text/event-stream")
      events = true
    }
    write("data: " + jsonCodec.toJson(data) + "\n\n")
  }

  override fun ping() = write(": ping\n\n")

  override fun done() = write("data: [DONE]\n\n")

  fun fail(error: ApiError) {
    if (events) event(error.payload()) else if (!started) json(error.status, error.payload())
  }
}

/**
 * Strict single-request HTTP subset for the pinned desktop bridge. Never accepts arbitrary URLs.
 */
class HotspotServer(
  private val binding: NetworkBinding,
  private val model: SharedModel,
  val pairing: PairingManager,
  private val generator: RemoteGeneration,
  private val activity: () -> Unit,
) : Closeable {
  private val identity = HeldCertificate.Builder().commonName("AURA").ecdsa256().build()
  private val tls = HandshakeCertificates.Builder().heldCertificate(identity).build().sslContext()
  private val listener =
    (tls.serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
      enabledProtocols = arrayOf("TLSv1.3", "TLSv1.2")
      bind(InetSocketAddress(binding.address, 0), 8)
      soTimeout = 1000
    }
  val address = "${binding.address.hostAddress}:${listener.localPort}"
  private val fingerprint =
    MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded).joinToString("") {
      "%02x".format(it)
    }
  val invitation = "aura1://$address/$fingerprint"
  private val clients = ConcurrentHashMap<Socket, Long>()
  private val workers = Executors.newFixedThreadPool(6)
  private val watchers = Executors.newCachedThreadPool()
  @Volatile private var closed = false

  fun serve(check: () -> Unit) {
    while (!closed) {
      check()
      val now = SystemClock.elapsedRealtime()
      clients.forEach { (socket, deadline) -> if (now >= deadline) runCatching { socket.close() } }
      val client =
        try {
          listener.accept() as SSLSocket
        } catch (_: SocketTimeoutException) {
          continue
        }
      if (closed || clients.size >= 6 || !binding.accepts(client.inetAddress)) {
        client.close()
        continue
      }
      clients[client] = now + 12_000
      workers.execute {
        try {
          client.soTimeout = 8000
          client.startHandshake()
          val reply = Reply(client.outputStream)
          try {
            handle(client, reply)
          } catch (e: ApiError) {
            reply.fail(e)
          } catch (_: Exception) {
            reply.fail(ApiError(503, "request_failed"))
          }
        } catch (_: Exception) {
          // Disconnected client or failed handshake. Never log credentials or request text.
        } finally {
          runCatching { client.close() }
          clients.remove(client)
        }
      }
    }
  }

  private fun handle(socket: SSLSocket, reply: Reply) {
    val input = socket.inputStream.buffered()
    val ip = requireNotNull(socket.inetAddress.hostAddress)
    val header = StringBuilder()
    while (!header.endsWith("\r\n\r\n")) {
      val byte = input.read()
      if (header.length >= 8192 || byte !in 32..126 && byte != 13 && byte != 10)
        throw ApiError(400, "invalid_headers")
      header.append(byte.toChar())
    }
    val lines = header.dropLast(4).toString().split("\r\n")
    if (!lines.first().endsWith(" HTTP/1.1")) throw ApiError(400, "invalid_http_version")
    val route = lines.first().removeSuffix(" HTTP/1.1")
    val fields = mutableMapOf<String, String>()
    for (line in lines.drop(1)) {
      val name = line.substringBefore(':').lowercase()
      if (!name.matches(Regex("[a-z0-9-]+")) || ':' !in line || name in fields)
        throw ApiError(400, "invalid_headers")
      fields[name] = line.substringAfter(':').trim()
    }
    if (
      fields["host"] != address ||
        "origin" in fields ||
        "transfer-encoding" in fields ||
        "content-encoding" in fields ||
        "expect" in fields
    )
      throw ApiError(400, "invalid_headers")
    val key = fields["authorization"]?.takeIf { it.startsWith("Bearer ") }?.drop(7) ?: ""
    when (route) {
      "POST /pair/start" -> return reply.json(200, pairing.begin(ip))
      "POST /pair/status" -> return reply.json(200, pairing.poll(ip, key))
    }
    if (!pairing.authorized(ip, key)) throw ApiError(401, "unauthorized")
    when (route) {
      "GET /v1/models" ->
        reply.json(
          200,
          mapOf(
            "object" to "list",
            "data" to
              listOf(
                mapOf("object" to "model", "id" to model.id, "created" to 0, "owned_by" to "aura")
              ),
          ),
        )
      "DELETE /aura/chat" -> {
        generator.clear(fields["x-aura-chat"] ?: throw ApiError(400, "missing_chat"))
        reply.json(200, mapOf("cleared" to true))
      }
      "POST /v1/chat/completions",
      "POST /aura/chat" -> {
        val size = fields["content-length"]?.toIntOrNull() ?: throw ApiError(400, "length_required")
        if (size !in 1..65536) throw ApiError(413, "invalid_body_size")
        if (fields["content-type"]?.substringBefore(';') != "application/json")
          throw ApiError(400, "expected_json")
        val body = ByteArray(size)
        DataInputStream(input).readFully(body)
        val prompt = Prompt.parse(body, model.id, route.endsWith("/aura/chat"))
        if (closed || !pairing.authorized(ip, key)) throw ApiError(401, "unauthorized")
        clients[socket] = SystemClock.elapsedRealtime() + 130_000
        socket.soTimeout = 0
        val disconnected = AtomicBoolean()
        watchers.execute {
          try {
            input.read()
          } catch (_: Exception) {} finally {
            disconnected.set(true)
          }
        }
        generator.run(prompt, reply, disconnected)
        activity()
      }
      else -> throw ApiError(404, "unknown_route")
    }
  }

  override fun close() {
    closed = true
    pairing.revoke()
    runCatching { listener.close() }
    clients.keys.forEach { runCatching { it.close() } }
    workers.shutdown()
    watchers.shutdown()
  }
}
