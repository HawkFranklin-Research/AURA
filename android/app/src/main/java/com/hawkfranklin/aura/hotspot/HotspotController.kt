package com.hawkfranklin.aura.hotspot

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import com.hawkfranklin.aura.BuildConfig
import com.hawkfranklin.aura.inference.LocalInferenceCoordinator
import kotlinx.coroutines.flow.*

sealed interface SharingMode {
  data class LocalApi(val network: NetworkBinding) : SharingMode
  data class WebRtcLink(val target: LinkTarget) : SharingMode
}

data class SharingState(
  val model: String? = null,
  val address: String = "",
  val invitation: String = "",
  val approval: Approval? = null,
  val peer: String? = null,
  val busy: Boolean = false,
  val stopping: Boolean = false,
  val notice: String? = null,
  val isWebRtc: Boolean = false,
) {
  val active
    get() = model != null

  val status
    get() =
      when {
        stopping -> "Stopping…"
        busy -> "Generating"
        peer != null -> "Connected"
        approval != null -> "Approve computer"
        address.isNotBlank() -> "Waiting for computer"
        isWebRtc -> "Connecting to AURA Link…"
        else -> "Starting…"
      }
}

class SharingSession(
  val model: SharedModel,
  val mode: SharingMode,
  drain: () -> Unit,
) {
  private var releasePhone: (() -> Unit)? = drain

  fun drain() {
    val release = checkNotNull(releasePhone)
    releasePhone = null
    release()
  }

  val id = secret()
  @Volatile var pairing: PairingManager? = null
  @Volatile var webRtc: WebRtcLinkSession? = null
  @Volatile var stopReason: String? = null

  fun update(change: (SharingState) -> SharingState) {
    HotspotController.update(this, change)
  }
}

object HotspotController {
  private val mutable = MutableStateFlow(SharingState())
  val state = mutable.asStateFlow()
  @Volatile
  var session: SharingSession? = null
    private set

  @Synchronized
  fun start(context: Context, model: SharedModel, network: NetworkBinding, drain: () -> Unit) {
    if (BuildConfig.DEBUG) startMode(context, model, SharingMode.LocalApi(network), drain)
  }

  @Synchronized
  fun startLink(context: Context, model: SharedModel, target: LinkTarget, drain: () -> Unit) {
    startMode(context, model, SharingMode.WebRtcLink(target), drain)
  }

  @Synchronized
  private fun startMode(context: Context, model: SharedModel, mode: SharingMode, drain: () -> Unit) {
    if (session != null) return
    if (!LocalInferenceCoordinator.reserve()) {
      mutable.value = SharingState(notice = "Wait for the phone model to finish, then try again.")
      return
    }
    val current = SharingSession(model, mode, drain)
    session = current
    mutable.value = SharingState(model = model.name, isWebRtc = mode is SharingMode.WebRtcLink)
    try {
      context.startForegroundService(
        Intent(context, HotspotService::class.java).putExtra("id", current.id)
      )
    } catch (_: Exception) {
      finish(current, "Could not start sharing. Keep AURA open and check permissions.")
    }
  }

  @Synchronized
  fun update(owner: SharingSession, change: (SharingState) -> SharingState) {
    if (session === owner && owner.stopReason == null) mutable.update(change)
  }

  fun decide(context: Context, id: String, allow: Boolean) {
    if (!context.getSystemService(KeyguardManager::class.java).isDeviceLocked) {
      session?.pairing?.decide(id, allow)
      session?.webRtc?.decide(id, allow)
    }
  }

  fun stop(reason: String = "Sharing stopped.", current: SharingSession? = session) {
    synchronized(this) {
      if (current == null || session !== current || current.stopReason != null) return
      current.stopReason = reason
      mutable.update { it.copy(stopping = true, invitation = "", approval = null, notice = reason) }
    }
    current?.pairing?.revoke()
    current?.webRtc?.close()
  }

  @Synchronized
  fun finish(owner: SharingSession, reason: String) {
    if (session !== owner) return
    session = null
    LocalInferenceCoordinator.release()
    mutable.value = SharingState(notice = reason)
  }
}
