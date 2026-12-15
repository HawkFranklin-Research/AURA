package com.hawkfranklin.aura.inference

import java.util.concurrent.atomic.AtomicBoolean

/** Only hold this monitor during admission, never while initializing or draining native work. */
object LocalInferenceCoordinator {
  @Volatile
  var reserved = false
    private set

  private var active = 0

  @Synchronized
  fun reserve(): Boolean {
    if (reserved || active != 0) return false
    reserved = true
    return true
  }

  @Synchronized
  fun release() {
    reserved = false
  }

  @Synchronized
  fun enter(): (() -> Unit)? {
    if (reserved) return null
    active++
    val finished = AtomicBoolean()
    return { if (finished.compareAndSet(false, true)) synchronized(this) { active-- } }
  }
}
