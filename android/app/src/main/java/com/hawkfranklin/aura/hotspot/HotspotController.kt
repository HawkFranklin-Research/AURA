package com.hawkfranklin.aura.hotspot

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import com.hawkfranklin.aura.BuildConfig
import com.hawkfranklin.aura.inference.LocalInferenceCoordinator
import kotlinx.coroutines.flow.*

data class SharingState(
  val model: String? = null,
  val address: String = "",
  val invitation: String = "",
  val approval: Approval? = null,
  val peer: String? = null,
  val busy: Boolean = false,
  val stopping: Boolean = false,
  val notice: String? = null,
) {
  val active
    get() = model != null

  val status
    get() =
      when {
        stopping -> "Stopping…"
        busy -> "Generating"
        peer != null -> "Connected"
        approval != null -> "Check pairing code"
        address.isNotBlank() -> "Waiting for computer"
        else -> "Starting…"
      }
}

class SharingSession(val model: SharedModel, val network: NetworkBinding, drain: () -> Unit) {
  private var releasePhone: (() -> Unit)? = drain

  fun drain() {
    val release = checkNotNull(releasePhone)
    releasePhone = null
    release()
  }

  val id = secret()
  @Volatile var pairing: PairingManager? = null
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
    if (!BuildConfig.DEBUG || session != null) return
    if (!LocalInferenceCoordinator.reserve()) {
      mutable.value = SharingState(notice = "Wait for the phone model to finish, then try again.")
      return
    }
    val current = SharingSession(model, network, drain)
    session = current
    mutable.value = SharingState(model = model.name)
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
    if (!context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
      session?.pairing?.decide(id, allow)
  }

  fun stop(reason: String = "Sharing stopped.", current: SharingSession? = session) {
    synchronized(this) {
      if (current == null || session !== current || current.stopReason != null) return
      current.stopReason = reason
      mutable.update { it.copy(stopping = true, invitation = "", approval = null, notice = reason) }
    }
    current?.pairing?.revoke()
  }

  @Synchronized
  fun finish(owner: SharingSession, reason: String) {
    if (session !== owner) return
    session = null
    LocalInferenceCoordinator.release()
    mutable.value = SharingState(notice = reason)
  }
}
