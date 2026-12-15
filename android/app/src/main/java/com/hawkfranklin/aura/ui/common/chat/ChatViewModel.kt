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

package com.hawkfranklin.aura.ui.common.chat

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import com.hawkfranklin.aura.common.processLlmResponse
import com.hawkfranklin.aura.data.DataStoreRepository
import com.hawkfranklin.aura.data.Model
import com.hawkfranklin.aura.data.Task
import com.hawkfranklin.aura.proto.ChatSessionProto
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "AGChatViewModel"

data class ChatUiState(
  /** Indicates whether the runtime is currently processing a message. */
  val inProgress: Boolean = false,

  /** Indicates whether the session is being reset. */
  val isResettingSession: Boolean = false,

  /**
   * Indicates whether the model is preparing (before outputting any result and after initializing).
   */
  val preparing: Boolean = false,

  /** A map of model names to lists of chat messages. */
  val messagesByModel: Map<String, MutableList<ChatMessage>> = mapOf(),

  /** A map of model names to the currently streaming chat message. */
  val streamingMessagesByModel: Map<String, ChatMessage> = mapOf(),

  /*
   * A map of model names to a map of chat messages to a boolean indicating whether the message is
   * showing the stats below it.
   */
  val showingStatsByModel: Map<String, MutableSet<ChatMessage>> = mapOf(),

  /** Persisted chat sessions, newest first. */
  val chatSessions: List<ChatSessionProto> = listOf(),

  /** A map of model names to active persisted session ids. */
  val currentSessionIdByModel: Map<String, String> = mapOf(),

  /** Models whose visible chat was restored and should replay text context on the next send. */
  val restoredContextModelNames: Set<String> = setOf(),
)

/** ViewModel responsible for managing the chat UI state and handling chat-related operations. */
abstract class ChatViewModel(private val dataStoreRepository: DataStoreRepository? = null) :
  ViewModel() {
  private val _uiState = MutableStateFlow(createUiState())
  val uiState = _uiState.asStateFlow()

  suspend fun renameSession(id: String, title: String) {
    val repository = dataStoreRepository ?: return
    val sessions = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      repository.renameChatSession(id, title)
      repository.readChatSessions()
    }
    _uiState.update { it.copy(chatSessions = sessions) }
  }

  fun loadChatSessions() {
    dataStoreRepository ?: return
    _uiState.update { it.copy(chatSessions = dataStoreRepository.readChatSessions()) }
  }

  fun addMessage(model: Model, message: ChatMessage) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList() ?: mutableListOf()
    newMessagesByModel[model.name] = newMessages
    // Remove prompt template message if it is the current last message.
    if (newMessages.size > 0 && newMessages.last().type == ChatMessageType.PROMPT_TEMPLATES) {
      newMessages.removeAt(newMessages.size - 1)
    }
    newMessages.add(message)
    _uiState.update { _uiState.value.copy(messagesByModel = newMessagesByModel) }
  }

  fun insertMessageAfter(model: Model, anchorMessage: ChatMessage, messageToAdd: ChatMessage) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList() ?: mutableListOf()
    newMessagesByModel[model.name] = newMessages
    // Find the index of the anchor message
    val anchorIndex = newMessages.indexOf(anchorMessage)
    if (anchorIndex != -1) {
      // Insert the new message after the anchor message
      newMessages.add(anchorIndex + 1, messageToAdd)
    }
    _uiState.update { _uiState.value.copy(messagesByModel = newMessagesByModel) }
  }

  fun removeMessageAt(model: Model, index: Int) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList()
    if (newMessages != null) {
      newMessagesByModel[model.name] = newMessages
      if (index >= 0 && index < newMessages.size) {
        newMessages.removeAt(index)
      }
    }
    _uiState.update { _uiState.value.copy(messagesByModel = newMessagesByModel) }
  }

  fun removeLastMessage(model: Model) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList() ?: mutableListOf()
    if (newMessages.size > 0) {
      newMessages.removeAt(newMessages.size - 1)
    }
    newMessagesByModel[model.name] = newMessages
    _uiState.update { _uiState.value.copy(messagesByModel = newMessagesByModel) }
  }

  fun clearAllMessages(model: Model) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    newMessagesByModel[model.name] = mutableListOf()
    _uiState.update { _uiState.value.copy(messagesByModel = newMessagesByModel) }
  }

  open fun startNewSession(model: Model) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newSessionIdByModel = _uiState.value.currentSessionIdByModel.toMutableMap()
    newMessagesByModel[model.name] = mutableListOf()
    newSessionIdByModel[model.name] = UUID.randomUUID().toString()
    _uiState.update {
      it.copy(
        messagesByModel = newMessagesByModel,
        currentSessionIdByModel = newSessionIdByModel,
        restoredContextModelNames = it.restoredContextModelNames - model.name,
      )
    }
  }

  fun persistCurrentSession(context: Context, task: Task, model: Model) {
    dataStoreRepository ?: return
    val messages = _uiState.value.messagesByModel[model.name]?.toList() ?: listOf()
    if (messages.isEmpty()) {
      return
    }
    val sessionId = getOrCreateCurrentSessionId(model)
    val session =
      buildChatSessionProto(
        context = context,
        sessionId = sessionId,
        task = task,
        model = model,
        messages = messages,
      )
    dataStoreRepository.upsertChatSession(session)
    loadChatSessions()
  }

  open fun loadSession(sessionId: String, model: Model) {
    dataStoreRepository ?: return
    val session = dataStoreRepository.readChatSessions().firstOrNull { it.sessionId == sessionId }
      ?: return
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newSessionIdByModel = _uiState.value.currentSessionIdByModel.toMutableMap()
    newMessagesByModel[model.name] = session.toChatMessages()
    newSessionIdByModel[model.name] = session.sessionId
    _uiState.update {
      it.copy(
        messagesByModel = newMessagesByModel,
        currentSessionIdByModel = newSessionIdByModel,
        chatSessions = dataStoreRepository.readChatSessions(),
        restoredContextModelNames = it.restoredContextModelNames + model.name,
      )
    }
  }

  fun deleteSession(context: Context, sessionId: String) {
    dataStoreRepository ?: return
    dataStoreRepository.deleteChatSession(sessionId)
    deleteChatSessionAttachments(context = context, sessionId = sessionId)
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newSessionIdByModel = _uiState.value.currentSessionIdByModel.toMutableMap()
    for ((modelName, activeSessionId) in _uiState.value.currentSessionIdByModel) {
      if (activeSessionId == sessionId) {
        newMessagesByModel[modelName] = mutableListOf()
        newSessionIdByModel[modelName] = UUID.randomUUID().toString()
      }
    }
    _uiState.update {
      it.copy(
        messagesByModel = newMessagesByModel,
        currentSessionIdByModel = newSessionIdByModel,
        chatSessions = dataStoreRepository.readChatSessions(),
        restoredContextModelNames = it.restoredContextModelNames - newMessagesByModel.keys,
      )
    }
  }

  fun clearSessions(context: Context) {
    dataStoreRepository ?: return
    for (session in dataStoreRepository.readChatSessions()) {
      deleteChatSessionAttachments(context = context, sessionId = session.sessionId)
    }
    dataStoreRepository.clearChatSessions()
    _uiState.update {
      it.copy(
        chatSessions = listOf(),
        messagesByModel = mapOf(),
        currentSessionIdByModel = mapOf(),
        restoredContextModelNames = setOf(),
      )
    }
  }

  fun markPhoneContextForRestore() {
    _uiState.update { it.copy(restoredContextModelNames = it.messagesByModel.filterValues { list -> list.isNotEmpty() }.keys.toSet()) }
  }

  fun buildInputWithRestoredContextIfNeeded(model: Model, latestInput: String): String {
    if (latestInput.isBlank() || !_uiState.value.restoredContextModelNames.contains(model.name)) {
      return latestInput
    }

    val messages = _uiState.value.messagesByModel[model.name].orEmpty()
      .filterIsInstance<ChatMessageText>()
      .filter { it.content.isNotBlank() && it.side != ChatSide.SYSTEM }

    _uiState.update { it.copy(restoredContextModelNames = it.restoredContextModelNames - model.name) }

    // The UI has already appended the current user turn. Keep it outside the restored transcript.
    val previous = if (messages.lastOrNull()?.let {
        it.side == ChatSide.USER && it.content == latestInput
      } == true) messages.dropLast(1) else messages
    val lastReply = previous.indexOfLast { it.side == ChatSide.AGENT }
    if (lastReply < 0) return latestInput
    val transcript = previous.take(lastReply + 1)
      .takeLast(8)
      .joinToString("\n") { message ->
        val speaker = if (message.side == ChatSide.USER) "User" else "Assistant"
        "$speaker: ${message.content.take(300)}"
      }

    return """
Earlier chat for context:
$transcript

Current user request:
$latestInput

Answer the current request directly.
""".trim()
  }

  fun getLastMessage(model: Model): ChatMessage? {
    return (_uiState.value.messagesByModel[model.name] ?: listOf()).lastOrNull()
  }

  fun updateLastTextMessageContentIncrementally(
    model: Model,
    partialContent: String,
    latencyMs: Float,
  ) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList() ?: mutableListOf()
    if (newMessages.size > 0) {
      val lastMessage = newMessages.last()
      if (lastMessage is ChatMessageText) {
        val newContent = processLlmResponse(response = "${lastMessage.content}${partialContent}")
        val newLastMessage =
          ChatMessageText(
            content = newContent,
            side = lastMessage.side,
            latencyMs = latencyMs,
            accelerator = lastMessage.accelerator,
          )
        newMessages.removeAt(newMessages.size - 1)
        newMessages.add(newLastMessage)
      }
    }
    newMessagesByModel[model.name] = newMessages
    val newUiState = _uiState.value.copy(messagesByModel = newMessagesByModel)
    _uiState.update { newUiState }
  }

  fun updateLastTextMessageLlmBenchmarkResult(
    model: Model,
    llmBenchmarkResult: ChatMessageBenchmarkLlmResult,
  ) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList() ?: mutableListOf()
    if (newMessages.size > 0) {
      val lastMessage = newMessages.last()
      if (lastMessage is ChatMessageText) {
        lastMessage.llmBenchmarkResult = llmBenchmarkResult
        newMessages.removeAt(newMessages.size - 1)
        newMessages.add(lastMessage)
      }
    }
    newMessagesByModel[model.name] = newMessages
    val newUiState = _uiState.value.copy(messagesByModel = newMessagesByModel)
    _uiState.update { newUiState }
  }

  fun replaceLastMessage(model: Model, message: ChatMessage, type: ChatMessageType) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList() ?: mutableListOf()
    if (newMessages.size > 0) {
      val index = newMessages.indexOfLast { it.type == type }
      if (index >= 0) {
        newMessages[index] = message
      }
    }
    newMessagesByModel[model.name] = newMessages
    val newUiState = _uiState.value.copy(messagesByModel = newMessagesByModel)
    _uiState.update { newUiState }
  }

  fun replaceMessage(model: Model, index: Int, message: ChatMessage) {
    val newMessagesByModel = _uiState.value.messagesByModel.toMutableMap()
    val newMessages = newMessagesByModel[model.name]?.toMutableList() ?: mutableListOf()
    if (index >= 0 && index < newMessages.size) {
      newMessages[index] = message
    }
    newMessagesByModel[model.name] = newMessages
    val newUiState = _uiState.value.copy(messagesByModel = newMessagesByModel)
    _uiState.update { newUiState }
  }

  fun updateStreamingMessage(model: Model, message: ChatMessage) {
    val newStreamingMessagesByModel = _uiState.value.streamingMessagesByModel.toMutableMap()
    newStreamingMessagesByModel[model.name] = message
    _uiState.update { _uiState.value.copy(streamingMessagesByModel = newStreamingMessagesByModel) }
  }

  fun setInProgress(inProgress: Boolean) {
    _uiState.update { _uiState.value.copy(inProgress = inProgress) }
  }

  fun setIsResettingSession(isResettingSession: Boolean) {
    _uiState.update { _uiState.value.copy(isResettingSession = isResettingSession) }
  }

  fun setPreparing(preparing: Boolean) {
    _uiState.update { _uiState.value.copy(preparing = preparing) }
  }

  fun addConfigChangedMessage(
    oldConfigValues: Map<String, Any>,
    newConfigValues: Map<String, Any>,
    model: Model,
  ) {
    Log.d(TAG, "Adding config changed message. Old: ${oldConfigValues}, new: $newConfigValues")
    val message =
      ChatMessageConfigValuesChange(
        model = model,
        oldValues = oldConfigValues,
        newValues = newConfigValues,
      )
    addMessage(message = message, model = model)
  }

  fun getMessageIndex(model: Model, message: ChatMessage): Int {
    return (_uiState.value.messagesByModel[model.name] ?: listOf()).indexOf(message)
  }

  fun isShowingStats(model: Model, message: ChatMessage): Boolean {
    return _uiState.value.showingStatsByModel[model.name]?.contains(message) ?: false
  }

  fun toggleShowingStats(model: Model, message: ChatMessage) {
    val newShowingStatsByModel = _uiState.value.showingStatsByModel.toMutableMap()
    val newShowingStats = newShowingStatsByModel[model.name]?.toMutableSet() ?: mutableSetOf()
    if (newShowingStats.contains(message)) {
      newShowingStats.remove(message)
    } else {
      newShowingStats.add(message)
    }
    newShowingStatsByModel[model.name] = newShowingStats
    _uiState.update { _uiState.value.copy(showingStatsByModel = newShowingStatsByModel) }
  }

  private fun createUiState(): ChatUiState {
    return ChatUiState()
  }

  private fun getOrCreateCurrentSessionId(model: Model): String {
    val existing = _uiState.value.currentSessionIdByModel[model.name]
    if (!existing.isNullOrBlank()) {
      return existing
    }
    val sessionId = UUID.randomUUID().toString()
    val newSessionIdByModel = _uiState.value.currentSessionIdByModel.toMutableMap()
    newSessionIdByModel[model.name] = sessionId
    _uiState.update { it.copy(currentSessionIdByModel = newSessionIdByModel) }
    return sessionId
  }
}
