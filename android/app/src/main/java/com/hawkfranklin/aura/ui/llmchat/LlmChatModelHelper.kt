/*
 * Copyright 2025 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.hawkfranklin.aura.ui.llmchat

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.hawkfranklin.aura.common.cleanUpMediapipeTaskErrorMessage
import com.hawkfranklin.aura.data.Model
import com.hawkfranklin.aura.inference.LocalEngineFactory
import com.hawkfranklin.aura.inference.LocalInferenceCoordinator
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException

private const val TAG = "AGLlmChatModelHelper"

typealias ResultListener = (partialResult: String, done: Boolean) -> Unit

typealias CleanUpListener = () -> Unit

data class LlmModelInstance(val engine: Engine, var conversation: Conversation)

object LlmChatModelHelper {
  // Indexed by model name.
  private val cleanUpListeners: MutableMap<String, CleanUpListener> = mutableMapOf()

  @OptIn(ExperimentalApi::class) // opt-in experimental flags
  fun initialize(
    context: Context,
    model: Model,
    supportImage: Boolean,
    supportAudio: Boolean,
    onDone: (String) -> Unit,
    systemMessage: Message? = null,
    tools: List<Any> = listOf(),
    enableConversationConstrainedDecoding: Boolean = false,
  ) {
    try {
      val engine = LocalEngineFactory.open(context, model, supportImage, supportAudio)
      try {
        val conversation =
          LocalEngineFactory.conversation(
            engine,
            model,
            systemMessage,
            tools,
            enableConversationConstrainedDecoding,
          )
        model.instance = LlmModelInstance(engine, conversation)
      } catch (e: Throwable) {
        runCatching { engine.close() }
        throw e
      }
    } catch (e: Exception) {
      onDone(cleanUpMediapipeTaskErrorMessage(e.message ?: "Unknown error"))
      return
    }
    onDone("")
  }

  @OptIn(ExperimentalApi::class) // opt-in experimental flags
  fun resetConversation(
    model: Model,
    supportImage: Boolean,
    supportAudio: Boolean,
    systemMessage: Message? = null,
    tools: List<Any> = listOf(),
    enableConversationConstrainedDecoding: Boolean = false,
  ) {
    val finish = LocalInferenceCoordinator.enter() ?: return
    try {
      val instance = model.instance as? LlmModelInstance ?: return
      instance.conversation.close()
      instance.conversation =
        LocalEngineFactory.conversation(
          instance.engine,
          model,
          systemMessage,
          tools,
          enableConversationConstrainedDecoding,
        )
    } catch (e: Exception) {
      Log.d(TAG, "Failed to reset conversation", e)
    } finally {
      finish()
    }
  }

  @Synchronized
  fun cleanUp(model: Model, onDone: () -> Unit) {
    if (model.instance == null) {
      return
    }

    val instance = model.instance as LlmModelInstance

    try {
      instance.conversation.close()
    } catch (e: Exception) {
      Log.e(TAG, "Failed to close the conversation: ${e.message}")
    }

    try {
      instance.engine.close()
    } catch (e: Exception) {
      Log.e(TAG, "Failed to close the engine: ${e.message}")
    }

    val onCleanUp = cleanUpListeners.remove(model.name)
    if (onCleanUp != null) {
      onCleanUp()
    }
    model.instance = null

    onDone()
    Log.d(TAG, "Clean up done.")
  }

  fun runInference(
    model: Model,
    input: String,
    resultListener: ResultListener,
    cleanUpListener: CleanUpListener,
    onError: (message: String) -> Unit = {},
    images: List<Bitmap> = listOf(),
    audioClips: List<ByteArray> = listOf(),
  ) {
    val finish = LocalInferenceCoordinator.enter() ?: return onError("Local inference is shared")
    try {
      val instance = model.instance as LlmModelInstance

      // Set listener.
      cleanUpListeners[model.name] = cleanUpListener

      val conversation = instance.conversation

      val contents = mutableListOf<Content>()
      for (image in images) {
        contents.add(Content.ImageBytes(image.toPngByteArray()))
      }
      for (audioClip in audioClips) {
        contents.add(Content.AudioBytes(audioClip))
      }
      // add the text after image and audio for the accurate last token
      if (input.trim().isNotEmpty()) {
        contents.add(Content.Text(input))
      }

      conversation.sendMessageAsync(
        Message.of(contents),
        object : MessageCallback {
          override fun onMessage(message: Message) {
            resultListener(message.toString(), false)
          }

          override fun onDone() {
            try {
              resultListener("", true)
            } finally {
              finish()
            }
          }

          override fun onError(throwable: Throwable) {
            try {
              if (throwable is CancellationException) {
                Log.i(TAG, "The inference is cancelled.")
                resultListener("", true)
              } else {
                Log.e(TAG, "onError", throwable)
                onError("Error: ${throwable.message}")
              }
            } finally {
              finish()
            }
          }
        },
      )
    } catch (e: Throwable) {
      finish()
      throw e
    }
  }

  private fun Bitmap.toPngByteArray(): ByteArray {
    val stream = ByteArrayOutputStream()
    this.compress(Bitmap.CompressFormat.PNG, 100, stream)
    return stream.toByteArray()
  }
}
