package com.hawkfranklin.aura.hotspot

import android.content.Context
import android.os.Build
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * WebRTC P2P bridge for AURA Link (aura.hawkfranklin.eu).
 *
 * Uses a short-lived WebSocket signaling handshake (no prompts/replies ever sent to signaling),
 * requires explicit on-phone approval, then streams tokens directly over an encrypted DTLS
 * WebRTC DataChannel (`aura-chat-v1`) backed by [RemoteGeneration].
 */
class WebRtcLinkSession(
  private val context: Context,
  private val model: SharedModel,
  private val target: LinkTarget,
  private val generator: RemoteGeneration,
  private val touch: () -> Unit,
  private val onState: (approval: Approval?, peer: String?, statusNotice: String?) -> Unit,
) : Closeable {

  private val client =
    OkHttpClient.Builder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(0, TimeUnit.MILLISECONDS)
      .pingInterval(20, TimeUnit.SECONDS)
      .build()

  private val chatExecutor = Executors.newSingleThreadExecutor { r ->
    Thread(r, "AURA-WebRTC-Chat").apply { isDaemon = true }
  }

  private val closed = AtomicBoolean(false)
  private val channelOpen = AtomicBoolean(false)
  private val pendingIce = mutableListOf<IceCandidate>()
  private var remoteReady = false
  private val approvedLatch = CountDownLatch(1)
  private val approvedDecision = AtomicBoolean(false)
  private val activeCancel = AtomicReference<AtomicBoolean?>(null)
  private val activeRequestId = AtomicReference<String?>(null)
  private val terminalError = AtomicReference<String?>(null)
  private val doneLatch = CountDownLatch(1)

  @Volatile private var ws: WebSocket? = null
  @Volatile private var factory: PeerConnectionFactory? = null
  @Volatile private var pc: PeerConnection? = null
  @Volatile private var dc: DataChannel? = null
  @Volatile private var sessionId: String? = target.sessionId
  @Volatile private var peerName: String = "Computer"
  @Volatile private var approvalId: String? = null
  private val chatId = "webrtc-${secret().take(12)}"

  fun decide(id: String, allow: Boolean) {
    if (approvalId != id) return
    approvedDecision.set(allow)
    approvedLatch.countDown()
  }

  fun run(guard: () -> Unit) {
    val deadline = SystemClock.elapsedRealtime() + 120_000L
    initWebRtcFactory()
    connectSignaling()

    // Wait for signaling + phone approval + P2P loop while respecting HotspotService guards
    while (!closed.get() && doneLatch.count > 0) {
      if (!channelOpen.get() && SystemClock.elapsedRealtime() >= deadline) {
        fail("Pairing timed out. Refresh the browser and try again.")
        break
      }
      guard()
      doneLatch.await(500, TimeUnit.MILLISECONDS)
    }
    terminalError.get()?.let { throw IllegalStateException(it) }
  }

  private fun initWebRtcFactory() {
    PeerConnectionFactory.initialize(
      PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
        .setEnableInternalTracer(false)
        .createInitializationOptions()
    )
    factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
  }

  private fun connectSignaling() {
    val request = Request.Builder().url(target.signalUrl).build()
    ws =
      client.newWebSocket(
        request,
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            val join =
              JSONObject()
                .put("type", "phone_join")
                .put("version", AURA_LINK_PROTOCOL_VERSION)
                .put("deviceName", Build.MODEL ?: "Android phone")
                .put("modelId", model.id)
                .put("modelName", model.name)
            target.sessionId?.let { join.put("sessionId", it) }
            target.pairSecret?.let { join.put("pairSecret", it) }
            target.pairCode?.let { join.put("pairCode", it) }
            webSocket.send(join.toString())
          }

          override fun onMessage(webSocket: WebSocket, text: String) {
            if (closed.get()) return
            runCatching { handleSignalMessage(JSONObject(text)) }
          }

          override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!channelOpen.get() && !closed.get()) {
              fail("Could not reach AURA Link pairing service. Check internet or hotspot connection.")
            }
          }

          override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!channelOpen.get() && !closed.get()) {
              fail("Pairing session closed before connecting.")
            }
          }
        },
      )
  }

  private fun handleSignalMessage(msg: JSONObject) {
    when (msg.optString("type")) {
      "session_joined" -> {
        if (approvalId != null) return
        sessionId = msg.optString("sessionId", sessionId ?: "")
        peerName = msg.optString("clientName", "Computer")
        val displayCode = msg.optString("pairCode", target.pairCode ?: "DIRECT")
        val id = secret()
        approvalId = id
        onState(Approval(id = id, code = displayCode, peer = peerName), null, null)

        // Wait asynchronously for user to tap Approve/Reject on phone
        Thread(
            {
              val decided = approvedLatch.await(120, TimeUnit.SECONDS)
              if (closed.get()) return@Thread
              if (!decided || !approvedDecision.get()) {
                sendSignal(JSONObject().put("type", "phone_rejected").put("sessionId", sessionId))
                fail(if (decided) "Connection declined." else "Approval timed out.")
                return@Thread
              }
              onState(null, null, "Approved $peerName — connecting directly…")
              sendSignal(
                JSONObject()
                  .put("type", "phone_approved")
                  .put("sessionId", sessionId)
                  .put("deviceName", Build.MODEL ?: "Android phone")
                  .put("modelId", model.id)
                  .put("modelName", model.name)
              )
            },
            "AURA-Link-Approval",
          )
          .start()
      }

      "sdp_offer" -> {
        if (!approvedDecision.get() || pc != null) return
        val sdpObj = msg.optJSONObject("sdp") ?: return
        val sdpText = sdpObj.optString("sdp")
        if (sdpText.isNotEmpty()) {
          handleOffer(SessionDescription(SessionDescription.Type.OFFER, sdpText))
        }
      }

      "ice_candidate" -> {
        if (!approvedDecision.get()) return
        val cand = msg.optJSONObject("candidate") ?: return
        val ice =
          IceCandidate(
            cand.optString("sdpMid"),
            cand.optInt("sdpMLineIndex", 0),
            cand.optString("candidate"),
          )
        // Trickle ICE may arrive before the offer or while setRemoteDescription is pending.
        val ready = synchronized(pendingIce) {
          if (!remoteReady && pendingIce.size < 128) pendingIce.add(ice)
          remoteReady
        }
        if (ready) pc?.addIceCandidate(ice)
      }

      "error" -> {
        fail(msg.optString("message", "Pairing failed. Refresh the QR code and try again."))
      }
    }
  }

  private fun handleOffer(offer: SessionDescription) {
    val rtcFactory = factory ?: return
    val iceServers =
      listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer(),
      )
    val config = PeerConnection.RTCConfiguration(iceServers).apply {
      sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
    }

    val peer =
      rtcFactory.createPeerConnection(
        config,
        object : PeerConnection.Observer {
          override fun onIceCandidate(candidate: IceCandidate) {
            val payload =
              JSONObject()
                .put("candidate", candidate.sdp)
                .put("sdpMid", candidate.sdpMid)
                .put("sdpMLineIndex", candidate.sdpMLineIndex)
            sendSignal(
              JSONObject()
                .put("type", "ice_candidate")
                .put("sessionId", sessionId)
                .put("candidate", payload)
            )
          }

          override fun onDataChannel(channel: DataChannel) {
            if (channel.label() == AURA_LINK_CHANNEL_LABEL) {
              bindDataChannel(channel)
            }
          }

          override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            if (
              state == PeerConnection.IceConnectionState.DISCONNECTED ||
                state == PeerConnection.IceConnectionState.FAILED ||
                state == PeerConnection.IceConnectionState.CLOSED
            ) {
              if (!closed.get()) fail("Computer disconnected.")
            }
          }

          override fun onSignalingChange(s: PeerConnection.SignalingState) {}
          override fun onIceConnectionReceivingChange(b: Boolean) {}
          override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
          override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
          override fun onAddStream(s: MediaStream) {}
          override fun onRemoveStream(s: MediaStream) {}
          override fun onRenegotiationNeeded() {}
        },
      )
    if (peer == null) {
      fail("Could not initialize peer connection.")
      return
    }

    pc = peer
    peer.setRemoteDescription(
      SimpleSdpObserver { ok ->
        if (!ok) {
          fail("Failed to apply browser offer.")
          return@SimpleSdpObserver
        }
        if (closed.get()) return@SimpleSdpObserver
        val earlyCandidates = synchronized(pendingIce) {
          remoteReady = true
          pendingIce.toList().also { pendingIce.clear() }
        }
        earlyCandidates.forEach { peer.addIceCandidate(it) }
        peer.createAnswer(
          object : SdpObserver {
            override fun onCreateSuccess(answer: SessionDescription) {
              peer.setLocalDescription(
                SimpleSdpObserver { setOk ->
                  if (setOk) {
                    val sdpJson =
                      JSONObject().put("type", "answer").put("sdp", answer.description)
                    sendSignal(
                      JSONObject()
                        .put("type", "sdp_answer")
                        .put("sessionId", sessionId)
                        .put("sdp", sdpJson)
                    )
                  }
                },
                answer,
              )
            }

            override fun onCreateFailure(err: String?) = fail("Failed to create WebRTC answer.")
            override fun onSetSuccess() {}
            override fun onSetFailure(err: String?) {}
          },
          MediaConstraints(),
        )
      },
      offer,
    )
  }

  private fun bindDataChannel(channel: DataChannel) {
    dc = channel
    channel.registerObserver(
      object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) {}

        override fun onStateChange() {
          when (channel.state()) {
            DataChannel.State.OPEN -> {
              channelOpen.set(true)
              touch()
              // Signaling WebSocket is no longer needed once direct encrypted P2P channel is open.
              runCatching { ws?.close(1000, "p2p_established") }
              ws = null
              onState(null, peerName, null)
              sendData(
                JSONObject()
                  .put("type", "hello")
                  .put("version", AURA_LINK_PROTOCOL_VERSION)
                  .put("deviceName", Build.MODEL ?: "Android phone")
                  .put("modelId", model.id)
                  .put("modelName", model.name)
              )
            }

            DataChannel.State.CLOSED -> {
              if (!closed.get()) fail("Computer disconnected.")
            }

            else -> {}
          }
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
          if (buffer.binary) return
          val bytes = ByteArray(buffer.data.remaining())
          buffer.data.get(bytes)
          val text = String(bytes, Charsets.UTF_8)
          runCatching { handleDataMessage(JSONObject(text)) }
        }
      }
    )
  }

  private fun handleDataMessage(msg: JSONObject) {
    touch()
    when (msg.optString("type")) {
      "chat" -> {
        val requestId = msg.optString("requestId").takeIf { it.isNotBlank() } ?: return
        val input = msg.optString("input").takeIf { it.isNotBlank() } ?: return
        if (activeRequestId.get() != null) {
          sendData(
            JSONObject()
              .put("type", "error")
              .put("requestId", requestId)
              .put("code", "busy")
              .put("message", "Phone is already generating a reply.")
          )
          return
        }
        val cancelFlag = AtomicBoolean(false)
        activeCancel.set(cancelFlag)
        activeRequestId.set(requestId)
        chatExecutor.execute { runGeneration(requestId, input, cancelFlag) }
      }

      "cancel" -> {
        val reqId = msg.optString("requestId")
        if (reqId.isEmpty() || reqId == activeRequestId.get()) {
          activeCancel.get()?.set(true)
        }
      }

      "reset" -> {
        activeCancel.get()?.set(true)
        chatExecutor.execute {
          runCatching { generator.clear(chatId) }
          sendData(JSONObject().put("type", "reset_ack"))
        }
      }

      "ping" -> {
        sendData(JSONObject().put("type", "pong").put("ts", msg.optLong("ts")))
      }
    }
  }

  private fun runGeneration(requestId: String, input: String, cancelFlag: AtomicBoolean) {
    val startedAt = SystemClock.elapsedRealtime()
    var firstTokenAt = 0L
    var finishReason = "stop"
    val reply =
      object : ReplySink {
        override fun event(data: Any) {
          val obj = runCatching { JSONObject(jsonCodec.toJson(data)) }.getOrNull() ?: return
          val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: return
          val delta = choice.optJSONObject("delta")?.optString("content", "") ?: ""
          if (delta.isNotEmpty()) {
            if (firstTokenAt == 0L) firstTokenAt = SystemClock.elapsedRealtime()
            sendData(
              JSONObject()
                .put("type", "delta")
                .put("requestId", requestId)
                .put("content", delta)
            )
          }
          val reason = choice.optString("finish_reason", "")
          if (reason.isNotEmpty() && reason != "null") {
            finishReason = reason
          }
        }

        override fun ping() {}

        override fun done() {
          val totalMs = SystemClock.elapsedRealtime() - startedAt
          val stats = JSONObject().put("totalMs", totalMs)
          if (firstTokenAt > 0L) stats.put("ttftMs", firstTokenAt - startedAt)
          sendData(
            JSONObject()
              .put("type", "done")
              .put("requestId", requestId)
              .put("finishReason", finishReason)
              .put("stats", stats)
          )
        }

        override fun json(status: Int, data: Any) {}
      }

    try {
      generator.run(
        Prompt(input = input, system = null, stream = true, chatId = chatId),
        reply,
        cancelFlag,
      )
    } catch (err: ApiError) {
      if (cancelFlag.get()) {
        sendData(
          JSONObject()
            .put("type", "done")
            .put("requestId", requestId)
            .put("finishReason", "cancelled")
        )
      } else {
        val code =
          when (err.status) {
            429 -> "busy"
            400 -> "context_limit"
            else -> "internal"
          }
        sendData(
          JSONObject()
            .put("type", "error")
            .put("requestId", requestId)
            .put("code", code)
            .put("message", err.message ?: "Generation failed.")
        )
      }
    } catch (_: Exception) {
      sendData(
        JSONObject()
          .put("type", "error")
          .put("requestId", requestId)
          .put("code", "internal")
          .put("message", "Generation interrupted.")
      )
    } finally {
      activeRequestId.compareAndSet(requestId, null)
      activeCancel.compareAndSet(cancelFlag, null)
    }
  }

  private fun sendSignal(payload: JSONObject) {
    runCatching { ws?.send(payload.toString()) }
  }

  private fun sendData(payload: JSONObject) {
    val channel = dc ?: return
    if (channel.state() != DataChannel.State.OPEN) return
    val bytes = payload.toString().toByteArray(Charsets.UTF_8)
    runCatching { channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false)) }
  }

  private fun fail(message: String) {
    terminalError.compareAndSet(null, message)
    doneLatch.countDown()
  }

  override fun close() {
    if (!closed.compareAndSet(false, true)) return
    activeCancel.get()?.set(true)
    approvedLatch.countDown()
    doneLatch.countDown()
    runCatching { ws?.close(1000, "stopped") }
    ws = null
    runCatching { dc?.close() }
    dc = null
    runCatching { pc?.close() }
    pc = null
    runCatching { factory?.dispose() }
    factory = null
    chatExecutor.shutdownNow()
    client.dispatcher.executorService.shutdown()
  }
}

private class SimpleSdpObserver(private val onResult: (Boolean) -> Unit) : SdpObserver {
  override fun onCreateSuccess(sdp: SessionDescription?) {}
  override fun onSetSuccess() = onResult(true)
  override fun onCreateFailure(err: String?) = onResult(false)
  override fun onSetFailure(err: String?) = onResult(false)
}
