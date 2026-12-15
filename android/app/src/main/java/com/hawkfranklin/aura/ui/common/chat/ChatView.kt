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

// import com.hawkfranklin.aura.ui.preview.PreviewChatModel
// import com.hawkfranklin.aura.ui.preview.PreviewModelManagerViewModel
// import com.hawkfranklin.aura.ui.preview.TASK_TEST1
// import com.hawkfranklin.aura.ui.theme.GalleryTheme
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hawkfranklin.aura.R
import com.hawkfranklin.aura.data.Model
import com.hawkfranklin.aura.data.ModelDownloadStatusType
import com.hawkfranklin.aura.data.Task
import com.hawkfranklin.aura.ui.common.ModelPageAppBar
import com.hawkfranklin.aura.ui.modelmanager.ModelInitializationStatusType
import com.hawkfranklin.aura.ui.modelmanager.ModelManagerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "AGChatView"

/**
 * A composable that displays a chat interface, allowing users to interact with different models
 * associated with a given task.
 *
 * This composable provides a horizontal pager for switching between models, a model selector for
 * configuring the selected model, and a chat panel for sending and receiving messages. It also
 * manages model initialization, cleanup, and download status, and handles navigation and system
 * back gestures.
 */
@Composable
fun ChatView(
  task: Task,
  viewModel: ChatViewModel,
  modelManagerViewModel: ModelManagerViewModel,
  onSendMessage: (Model, List<ChatMessage>) -> Unit,
  onRunAgainClicked: (Model, ChatMessage) -> Unit,
  navigateUp: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenModelPicker: (() -> Unit)? = null,
  onOnlineSession: ((com.hawkfranklin.aura.proto.ChatSessionProto) -> Unit)? = null,
  onResetSessionClicked: (Model) -> Unit = {},
  onStreamImageMessage: (Model, ChatMessageImage) -> Unit = { _, _ -> },
  onStopButtonClicked: (Model) -> Unit = {},
  showStopButtonInInputWhenInProgress: Boolean = false,
) {
  val uiState by viewModel.uiState.collectAsState()
  val modelManagerUiState by modelManagerViewModel.uiState.collectAsState()
  val selectedModel = modelManagerUiState.selectedModel

  // Image viewer related.
  var selectedImageIndex by remember { mutableIntStateOf(-1) }
  var allImageViewerImages by remember { mutableStateOf<List<Bitmap>>(listOf()) }
  var showImageViewer by remember { mutableStateOf(false) }

  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val scope = rememberCoroutineScope()
  val drawerState = rememberDrawerState(DrawerValue.Closed)
  var navigatingUp by remember { mutableStateOf(false) }
  var resumeTick by remember { mutableIntStateOf(0) }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        navigatingUp = false
        resumeTick++
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val handleNavigateUp = {
    navigatingUp = true
    navigateUp()

    // clean up all models.
    scope.launch(Dispatchers.Default) {
      for (model in task.models) {
        modelManagerViewModel.cleanupModel(context = context, task = task, model = model)
      }
    }
  }

  LaunchedEffect(Unit) { viewModel.loadChatSessions() }

  // Initialize model when model/download state changes or after returning to foreground.
  val curDownloadStatus = modelManagerUiState.modelDownloadStatus[selectedModel.name]
  val sharing by com.hawkfranklin.aura.hotspot.HotspotController.state.collectAsState()
  LaunchedEffect(curDownloadStatus, selectedModel.name, sharing.active, resumeTick) {
    if (!navigatingUp && !sharing.active) {
      if (curDownloadStatus?.status == ModelDownloadStatusType.SUCCEEDED) {
        Log.d(TAG, "Initializing model '${selectedModel.name}' from ChatView launched effect")
        modelManagerViewModel.initializeModel(context, task = task, model = selectedModel)
      }
    }
  }

  // Handle system's edge swipe.
  BackHandler(enabled = true) {
    if (sharing.active) {
      navigateUp()
    } else if (drawerState.isOpen) {
      scope.launch { drawerState.close() }
    } else {
      val modelInitializationStatus =
        modelManagerUiState.modelInitializationStatus[selectedModel.name]
      val isModelInitializing =
        modelInitializationStatus?.status == ModelInitializationStatusType.INITIALIZING
      if (!isModelInitializing && !uiState.inProgress) {
        handleNavigateUp()
      }
    }
  }

  ModalNavigationDrawer(
    gesturesEnabled = !sharing.active,
    drawerState = drawerState,
    drawerContent = {
      ModalDrawerSheet {
        ChatHistorySideSheetContent(
          history = uiState.chatSessions.filter { it.taskId == task.id },
          onNewChatClicked = {
            scope.launch { drawerState.close() }
            if (!sharing.active && !uiState.inProgress) {
              onResetSessionClicked(selectedModel)
            }
          },
          onHistoryItemClicked = { sessionId ->
            scope.launch { drawerState.close() }
            if (!sharing.active && !uiState.inProgress) {
              val session = uiState.chatSessions.firstOrNull { it.sessionId == sessionId }
              if (session?.providerId == "openrouter") {
                onOnlineSession?.invoke(session)
                return@ChatHistorySideSheetContent
              }
              val sessionModel =
                task.models.firstOrNull { it.name == session?.originalModel }
              if (sessionModel == null) {
                android.widget.Toast.makeText(context, "The original local model is unavailable.", android.widget.Toast.LENGTH_LONG).show()
                return@ChatHistorySideSheetContent
              }
              // A restored transcript must not be appended to another session's runtime context.
              com.hawkfranklin.aura.ui.llmchat.LlmChatModelHelper.resetConversation(
                sessionModel, sessionModel.llmSupportImage, sessionModel.llmSupportAudio)

              if (sessionModel.name != selectedModel.name) {
                modelManagerViewModel.selectModel(model = sessionModel)
              }
              viewModel.loadSession(sessionId = sessionId, model = sessionModel)
            }
          },
          onHistoryItemDeleted = { sessionId ->
            viewModel.deleteSession(context = context, sessionId = sessionId)
          },
          onHistoryItemRenamed = viewModel::renameSession,
          actionsEnabled = !uiState.inProgress && !uiState.preparing && !uiState.isResettingSession,
          onHistoryItemsDeleteAll = { viewModel.clearSessions(context = context) },
          onDismissed = { scope.launch { drawerState.close() } },
        )
      }
    },
  ) {
    Scaffold(
      modifier = modifier,
      topBar = {
        ModelPageAppBar(
          task = task,
          onOpenModelPicker = onOpenModelPicker,
          model = selectedModel,
          modelManagerViewModel = modelManagerViewModel,
          canShowResetSessionButton = true,
          isResettingSession = uiState.isResettingSession,
          inProgress = uiState.inProgress,
          modelPreparing = uiState.preparing,
          navigationIcon = Icons.Rounded.Menu,
          navigationContentDescription = "Open chat history",
          onResetSessionClicked = onResetSessionClicked,
          onConfigChanged = { old, new ->
            viewModel.addConfigChangedMessage(
              oldConfigValues = old,
              newConfigValues = new,
              model = selectedModel,
            )
          },
          onBackClicked = {
            if (!sharing.active && !uiState.inProgress) {
              scope.launch { drawerState.open() }
            }
          },
          onModelSelected = { prevModel, curModel ->
            if (prevModel.name != curModel.name) {
              modelManagerViewModel.cleanupModel(context = context, task = task, model = prevModel)
            }
            modelManagerViewModel.selectModel(model = curModel)
          },
        )
      },
    ) { innerPadding ->
    Box {
      // val curSelectedModel = task.models[pageIndex]
      val curModelDownloadStatus = modelManagerUiState.modelDownloadStatus[selectedModel.name]

      Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AnimatedContent(
          targetState = curModelDownloadStatus?.status == ModelDownloadStatusType.SUCCEEDED
        ) { targetState ->
          when (targetState) {
            // Main UI when model is downloaded.
            true ->
              ChatPanel(
                modelManagerViewModel = modelManagerViewModel,
                task = task,
                selectedModel = selectedModel,
                viewModel = viewModel,
                innerPadding = innerPadding,
                navigateUp = navigateUp,
                onSendMessage = { m, items -> if (!sharing.active) onSendMessage(m, items) },
                onRunAgainClicked = onRunAgainClicked,
                onStreamImageMessage = onStreamImageMessage,
                onStreamEnd = { averageFps ->
                  viewModel.addMessage(
                    model = selectedModel,
                    message =
                      ChatMessageInfo(
                        content = "Live camera session ended. Average FPS: $averageFps"
                      ),
                  )
                },
                onStopButtonClicked = { onStopButtonClicked(selectedModel) },
                onImageSelected = { bitmaps, selectedBitmapIndex ->
                  selectedImageIndex = selectedBitmapIndex
                  allImageViewerImages = bitmaps
                  showImageViewer = true
                },
                modifier = Modifier.weight(1f),
                showStopButtonInInputWhenInProgress = showStopButtonInInputWhenInProgress,
              )
            // Model download
            false ->
              ModelDownloadStatusInfoPanel(
                model = selectedModel,
                task = task,
                modelManagerViewModel = modelManagerViewModel,
              )
          }
        }
      }

      if (sharing.active) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize().padding(innerPadding)) {
          Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.Text("Local chat is paused during sharing.")
            androidx.compose.material3.TextButton(onClick = { onOpenModelPicker?.invoke() }) {
              androidx.compose.material3.Text("Manage sharing or use OpenRouter")
            }
          }
        }
      }

      // Image viewer.
      AnimatedVisibility(
        visible = showImageViewer,
        enter = slideInVertically(initialOffsetY = { fullHeight -> fullHeight }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { fullHeight -> fullHeight }) + fadeOut(),
      ) {
        val pagerState =
          rememberPagerState(
            pageCount = { allImageViewerImages.size },
            initialPage = selectedImageIndex,
          )
        val scrollEnabled = remember { mutableStateOf(true) }
        Box(modifier = Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding())) {
          HorizontalPager(
            state = pagerState,
            userScrollEnabled = scrollEnabled.value,
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.95f)),
          ) { page ->
            allImageViewerImages[page].let { image ->
              ZoomableImage(bitmap = image.asImageBitmap(), pagerState = pagerState)
            }
          }

          // Close button.
          IconButton(
            onClick = { showImageViewer = false },
            colors =
              IconButtonDefaults.iconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
              ),
            modifier = Modifier.offset(x = (-8).dp, y = 8.dp).align(Alignment.TopEnd),
          ) {
            Icon(
              Icons.Rounded.Close,
              contentDescription = stringResource(R.string.cd_close_image_viewer_icon),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
    }
  }
}

// @Preview
// @Composable
// fun ChatScreenPreview() {
//   GalleryTheme {
//     val context = LocalContext.current
//     val task = TASK_TEST1
//     ChatView(
//       task = task,
//       viewModel = PreviewChatModel(context = context),
//       modelManagerViewModel = PreviewModelManagerViewModel(context = context),
//       onSendMessage = { _, _ -> },
//       onRunAgainClicked = { _, _ -> },
//       onBenchmarkClicked = { _, _, _, _ -> },
//       navigateUp = {},
//     )
//   }
// }
