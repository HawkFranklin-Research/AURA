package com.hawkfranklin.aura.hotspot

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import com.hawkfranklin.aura.MainActivity
import java.util.concurrent.atomic.AtomicLong

class HotspotService : Service() {
  private var owner: SharingSession? = null
  private val channel = "aura_sharing"

  override fun onBind(intent: Intent?) = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val session = HotspotController.session
    if (session == null || session.id != intent?.getStringExtra("id")) {
      if (owner == null) stopSelf()
      return START_NOT_STICKY
    }
    if (intent.action == "STOP") {
      HotspotController.stop(current = session)
      return START_NOT_STICKY
    }
    if (owner != null) return START_NOT_STICKY
    owner = session
    try {
      val manager = getSystemService(NotificationManager::class.java)
      manager.createNotificationChannel(
        NotificationChannel(channel, "AI Hotspot", NotificationManager.IMPORTANCE_LOW)
      )
      check(
        manager.areNotificationsEnabled() && manager.getNotificationChannel(channel).importance > 0
      )
      val open =
        PendingIntent.getActivity(
          this,
          0,
          Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
          PendingIntent.FLAG_IMMUTABLE,
        )
      val stop =
        PendingIntent.getService(
          this,
          1,
          Intent(this, HotspotService::class.java).setAction("STOP").putExtra("id", session.id),
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
      val notification =
        Notification.Builder(this, channel)
          .setSmallIcon(android.R.drawable.stat_sys_upload)
          .setContentTitle("AURA · AI Hotspot")
          .setContentText("Sharing a local model. Tap to manage.")
          .setContentIntent(open)
          .setOngoing(true)
          .setVisibility(Notification.VISIBILITY_PRIVATE)
          .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
          .addAction(Notification.Action.Builder(null, "Stop", stop).build())
          .build()
      startForeground(405, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
      Thread({ serve(session) }, "AURA sharing").start()
    } catch (_: Exception) {
      finish(
        session,
        "Sharing unavailable. Enable the AI Hotspot notification and check permissions.",
      )
    }
    return START_NOT_STICKY
  }

  private fun serve(session: SharingSession) {
    var failure = "Could not load the model. Check its download and available memory."
    try {
      session.drain()
      if (session.stopReason != null) return
      val power = getSystemService(PowerManager::class.java)
      val battery = getSystemService(BatteryManager::class.java)
      val notifications = getSystemService(NotificationManager::class.java)
      val last = AtomicLong(SystemClock.elapsedRealtime())
      fun touch() {
        last.set(SystemClock.elapsedRealtime())
      }
      fun guard() {
        val networkLost =
          (session.mode as? SharingMode.LocalApi)?.let { it.network !in NetworkBinding.available(this) }
            ?: false
        val reason =
          when {
            session.stopReason != null -> session.stopReason
            power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ->
              "Phone too warm. Let it cool before sharing."
            !battery.isCharging &&
              battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) in 0..14 ->
              "Battery below 15%. Plug in before sharing."
            networkLost ->
              "Network changed. Start a new session."
            !notifications.areNotificationsEnabled() ||
              notifications.getNotificationChannel(channel).importance == 0 ->
              "Sharing notifications disabled."
            session.pairing?.expired() == true -> "Pairing expired. Start sharing again."
            SystemClock.elapsedRealtime() - last.get() >= 900_000 ->
              "Sharing stopped after 15 minutes of inactivity."
            else -> null
          }
        if (reason != null) {
          HotspotController.stop(reason, session)
          throw InterruptedException()
        }
      }
      guard()
      RemoteGeneration(this, session.model) { busy ->
          touch()
          session.update { it.copy(busy = busy) }
        }
        .use { generator ->
          when (val mode = session.mode) {
            is SharingMode.LocalApi -> {
              failure = "Could not share on that network. Check local network access and try again."
              guard()
              val pairing =
                PairingManager(SystemClock::elapsedRealtime) { approval, peer ->
                  if (peer != null) touch()
                  session.update {
                    it.copy(
                      approval = approval,
                      peer = peer,
                      invitation = if (peer == null) it.invitation else "",
                    )
                  }
                }
              session.pairing = pairing
              HotspotServer(mode.network, session.model, pairing, generator, ::touch).use { server ->
                session.update { it.copy(address = server.address, invitation = server.invitation) }
                server.serve(::guard)
              }
            }

            is SharingMode.WebRtcLink -> {
              failure = "Could not connect to AURA Link. Check your network and try again."
              guard()
              WebRtcLinkSession(
                  context = this,
                  model = session.model,
                  target = mode.target,
                  generator = generator,
                  touch = ::touch,
                ) { approval, peer, notice ->
                  if (peer != null) touch()
                  session.update {
                    it.copy(
                      approval = approval,
                      peer = peer,
                      notice = notice ?: it.notice,
                    )
                  }
                }
                .use { link ->
                  session.webRtc = link
                  link.run(::guard)
                }
            }
          }
        }
    } catch (e: IllegalStateException) {
      if (!e.message.isNullOrBlank()) failure = e.message!!
    } catch (_: Exception) {
      // Only publish actionable, non-sensitive status messages.
    } finally {
      Handler(mainLooper).post { finish(session, session.stopReason ?: failure) }
    }
  }

  private fun finish(session: SharingSession, reason: String) {
    owner = null
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
    HotspotController.finish(session, reason)
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    HotspotController.stop(current = owner)
  }

  override fun onDestroy() {
    HotspotController.stop(current = owner)
    super.onDestroy()
  }
}
