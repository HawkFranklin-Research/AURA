package com.hawkfranklin.aura.hotspot

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.google.ai.edge.litertlm.*
import com.hawkfranklin.aura.inference.LocalEngineFactory
import java.io.Closeable
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import java.util.concurrent.locks.ReentrantLock

/** A single native engine. Only the request thread touches its conversation, outside callbacks. */
class RemoteGeneration(
  context: Context,
  private val shared: SharedModel,
  private val busy: (Boolean) -> Unit,
) : Closeable {
  private val model = shared.verified(context)
  private val power = context.getSystemService(PowerManager::class.java)
  private val engine = LocalEngineFactory.open(context, model, false, false)
  private val lock = ReentrantLock()
  private var chat: Conversation? = null
  private var handle: String? = null
  private var used = 0
  @Volatile private var closing = false

  private fun reset() {
    val old = chat
    chat = null
    handle = null
    used = 0
    old?.close()
  }

  fun clear(id: String) {
    if (!lock.tryLock()) throw ApiError(429, "busy")
    try {
      if (handle == id) reset()
    } finally {
      lock.unlock()
    }
  }

  @OptIn(ExperimentalApi::class)
  fun run(prompt: Prompt, output: ReplySink, disconnected: AtomicBoolean) {
    if (!lock.tryLock()) throw ApiError(429, "busy")
    var wake: PowerManager.WakeLock? = null
    try {
      if (closing) throw ApiError(503, "stopping")
      if (handle != null && handle != prompt.chatId) throw ApiError(409, "clear_browser_chat_first")
      val cost = prompt.input.toByteArray().size + (prompt.system?.toByteArray()?.size ?: 0) + 48
      if (used + cost + 128 > shared.budget) throw ApiError(400, "shorten_prompt_or_start_new_chat")
      wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AURA:Generation")
      wake.acquire(130_000L)
      busy(true)
      val current =
        chat
          ?: LocalEngineFactory.conversation(
              engine,
              model,
              prompt.system?.let { Message.of(listOf(Content.Text(it))) },
            )
            .also {
              chat = it
              handle = prompt.chatId
            }
      val complete = Completion(shared.id)
      val text = StringBuilder()
      val queue = ArrayBlockingQueue<String>(128)
      val terminal = CountDownLatch(1)
      val failed = AtomicBoolean()
      val deadline = SystemClock.elapsedRealtime() + 120_000
      var success = false
      var started = false
      try {
        if (prompt.stream) output.event(complete.start())
        current.sendMessageAsync(
          Message.of(listOf(Content.Text(prompt.input))),
          object : MessageCallback {
            override fun onMessage(message: Message) {
              if (!queue.offer(message.toString())) failed.set(true)
            }

            override fun onDone() = terminal.countDown()

            override fun onError(throwable: Throwable) {
              failed.set(true)
              terminal.countDown()
            }
          },
        )
        started = true
        var heartbeat = SystemClock.elapsedRealtime()
        while (terminal.count > 0 || queue.isNotEmpty()) {
          if (closing || disconnected.get()) throw ApiError(503, "cancelled")
          if (failed.get()) throw ApiError(503, "generation_failed")
          if (SystemClock.elapsedRealtime() >= deadline) throw ApiError(503, "generation_timeout")
          val part = queue.poll(100, TimeUnit.MILLISECONDS)
          if (part != null) {
            text.append(part)
            if (prompt.stream) output.event(complete.delta(part))
          } else if (prompt.stream && SystemClock.elapsedRealtime() - heartbeat > 5000) {
            output.ping()
            heartbeat = SystemClock.elapsedRealtime()
          }
        }
        if (failed.get() || closing || disconnected.get()) throw ApiError(503, "generation_failed")
        val tokens = runCatching { current.getBenchmarkInfo().lastDecodeTokenCount }.getOrDefault(0)
        used += cost + if (tokens > 0) tokens else text.toString().toByteArray().size
        // The budget includes an upper estimate for prompt bytes. It is not a tokenizer.
        val reason = if (used >= shared.budget) "length" else "stop"
        if (prompt.stream) {
          output.event(complete.end(reason))
          output.done()
        } else output.json(200, complete.response(text.toString(), reason))
        success = true
      } finally {
        if (started && terminal.count > 0) {
          runCatching { current.cancelProcess() }
          // Never race native shutdown. Keep ownership until the terminal callback.
          if (!terminal.await(8, TimeUnit.SECONDS)) {
            HotspotController.stop("Cancellation stalled. Restart AURA if sharing does not stop.")
            terminal.await()
          }
        }
        if (!success || prompt.chatId == null) reset()
      }
    } finally {
      try {
        wake?.let { if (it.isHeld) it.release() }
        busy(false)
      } finally {
        lock.unlock()
      }
    }
  }

  override fun close() {
    closing = true
    lock.lock()
    try {
      reset()
    } finally {
      try {
        engine.close()
      } finally {
        lock.unlock()
      }
    }
  }
}
