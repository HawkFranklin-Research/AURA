package com.hawkfranklin.aura.inference

import android.content.Context
import com.google.ai.edge.litertlm.*
import com.hawkfranklin.aura.data.*

object LocalEngineFactory {
  fun open(context: Context, model: Model, vision: Boolean, audio: Boolean): Engine {
    val path = model.getPath(context)
    val backend =
      when (model.getStringConfigValue(ConfigKeys.ACCELERATOR, Accelerator.GPU.label)) {
        Accelerator.GPU.label -> Backend.GPU
        else -> Backend.CPU
      }
    val engine =
      Engine(
        EngineConfig(
          modelPath = path,
          backend = backend,
          visionBackend = if (vision) Backend.GPU else null,
          audioBackend = if (audio) Backend.CPU else null,
          maxNumTokens = model.getIntConfigValue(ConfigKeys.MAX_TOKENS, DEFAULT_MAX_TOKEN),
          cacheDir =
            if (path.startsWith("/data/local/tmp")) context.getExternalFilesDir(null)?.absolutePath
            else null,
        )
      )
    try {
      engine.initialize()
      return engine
    } catch (e: Throwable) {
      runCatching { engine.close() }
      throw e
    }
  }

  @OptIn(ExperimentalApi::class)
  @Synchronized
  fun conversation(
    engine: Engine,
    model: Model,
    system: Message? = null,
    tools: List<Any> = emptyList(),
    constrained: Boolean = false,
  ): Conversation {
    val previous = ExperimentalFlags.enableConversationConstrainedDecoding
    try {
      ExperimentalFlags.enableConversationConstrainedDecoding = constrained
      return engine.createConversation(
        ConversationConfig(
          samplerConfig =
            SamplerConfig(
              topK = model.getIntConfigValue(ConfigKeys.TOPK, DEFAULT_TOPK),
              topP = model.getFloatConfigValue(ConfigKeys.TOPP, DEFAULT_TOPP).toDouble(),
              temperature =
                model.getFloatConfigValue(ConfigKeys.TEMPERATURE, DEFAULT_TEMPERATURE).toDouble(),
            ),
          systemMessage = system,
          tools = tools,
        )
      )
    } finally {
      ExperimentalFlags.enableConversationConstrainedDecoding = previous
    }
  }
}
