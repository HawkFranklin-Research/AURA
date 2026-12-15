package com.hawkfranklin.aura.ui.hotspot

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.hawkfranklin.aura.BuildConfig
import com.hawkfranklin.aura.hotspot.*
import kotlinx.coroutines.*

@Composable
fun SharingBanner(state: SharingState, manage: () -> Unit) {
  Surface(color = MaterialTheme.colorScheme.primaryContainer) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        "AI Hotspot · ${state.status}",
        Modifier.weight(1f),
        style = MaterialTheme.typography.labelLarge,
      )
      TextButton(onClick = manage) { Text("Manage") }
      TextButton(onClick = { HotspotController.stop() }, enabled = !state.stopping) { Text("Stop") }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotspotSheet(
  state: SharingState,
  phoneBusy: Boolean,
  downloaded: Set<String>,
  start: (SharedModel, NetworkBinding) -> Unit,
  startLink: (SharedModel, LinkTarget) -> Unit,
  choose: () -> Unit,
  dismiss: () -> Unit,
) {
  val context = LocalContext.current
  var selectedTab by remember { mutableIntStateOf(0) } // 0 = AURA Link (WebRTC), 1 = Developer API
  var refresh by remember { mutableIntStateOf(0) }
  var networks by remember { mutableStateOf<List<NetworkBinding>>(emptyList()) }
  var models by remember { mutableStateOf<List<SharedModel>>(emptyList()) }
  var model by remember { mutableStateOf<SharedModel?>(null) }
  var network by remember { mutableStateOf<NetworkBinding?>(null) }
  var loading by remember { mutableStateOf(true) }
  var permissionNotice by remember { mutableStateOf(false) }
  var showQrScanner by remember { mutableStateOf(false) }
  var manualCode by remember { mutableStateOf("") }
  var codeError by remember { mutableStateOf<String?>(null) }
  var pendingLinkTarget by remember { mutableStateOf<LinkTarget?>(null) }

  val permission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      permissionNotice = !granted
      if (granted) {
        val target = pendingLinkTarget
        val chosenModel = model
        pendingLinkTarget = null
        if (target != null && chosenModel != null) {
          startLink(chosenModel, target)
        }
      }
    }

  fun launchLinkWithPermission(chosenModel: SharedModel, target: LinkTarget) {
    if (
      Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      pendingLinkTarget = target
      permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      startLink(chosenModel, target)
    }
  }

  LaunchedEffect(refresh, state.active, downloaded) {
    if (!state.active) {
      loading = true
      withContext(Dispatchers.IO) {
          NetworkBinding.available(context) to
            SharedModel.installed(context).filter { it.name in downloaded }
        }
        .let { (available, installed) ->
          networks = available
          models = installed
          model = installed.find { it == model } ?: installed.firstOrNull()
          network = available.find { it == network } ?: available.singleOrNull()
        }
      loading = false
    }
  }

  if (showQrScanner) {
    QrScannerDialog(
      onScanned = { target ->
        showQrScanner = false
        val chosen = model
        if (chosen != null) launchLinkWithPermission(chosen, target)
      },
      onDismiss = { showQrScanner = false },
    )
  }

  ModalBottomSheet(
    onDismissRequest = dismiss,
    properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.Inherit),
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    val sheetView = LocalView.current
    DisposableEffect(sheetView) {
      val prev = sheetView.keepScreenOn
      sheetView.keepScreenOn = true
      onDispose { sheetView.keepScreenOn = prev }
    }
    Column(
      Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text("AI Hotspot", style = MaterialTheme.typography.headlineSmall)
      if (state.active) {
        Text("${state.model} · ${state.status}", style = MaterialTheme.typography.titleMedium)
        if (state.address.isNotEmpty()) Text(state.address)
        val approval = state.approval
        when {
          state.stopping -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            state.notice?.takeIf { it.contains("Restart") }?.let { Text(it) }
          }
          approval != null -> {
            Text(
              if (state.isWebRtc) "Allow ${approval.peer} to chat using ${state.model}?"
              else "Approve ${approval.peer} only if this code matches the computer."
            )
            Text(approval.code, style = MaterialTheme.typography.displayMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(onClick = { HotspotController.decide(context, approval.id, true) }) {
                Text("Approve")
              }
              TextButton(onClick = { HotspotController.decide(context, approval.id, false) }) {
                Text("Reject")
              }
            }
          }
          state.peer != null ->
            Text(
              if (state.isWebRtc)
                "Connected directly to ${state.peer} via encrypted WebRTC. Sharing stops after 15 minutes of inactivity."
              else
                "Paired with ${state.peer}. Keep both devices on this network. Sharing stops after 15 minutes of inactivity."
            )
          state.invitation.isNotEmpty() -> {
            Text(
              "Run AURA Link on the computer. Paste this invitation within two minutes, then compare the codes."
            )
            val bitmap =
              remember(state.invitation) {
                val matrix =
                  QRCodeWriter().encode(state.invitation, BarcodeFormat.QR_CODE, 420, 420)
                Bitmap.createBitmap(
                    IntArray(420 * 420) { if (matrix[it % 420, it / 420]) -16777216 else -1 },
                    420,
                    420,
                    Bitmap.Config.ARGB_8888,
                  )
                  .asImageBitmap()
              }
            Image(
              bitmap,
              "Pairing invitation",
              Modifier.size(184.dp).align(Alignment.CenterHorizontally),
            )
            Text(state.invitation, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
              onClick = {
                context
                  .getSystemService(android.content.ClipboardManager::class.java)
                  .setPrimaryClip(
                    android.content.ClipData.newPlainText("AURA invitation", state.invitation)
                  )
              }
            ) {
              Text("Copy invitation")
            }
          }
          else -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
          }
        }
        Button(
          onClick = { HotspotController.stop() },
          enabled = !state.stopping,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Stop sharing")
        }
      } else {
        state.notice?.let { notice ->
          Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              notice,
              color = MaterialTheme.colorScheme.onErrorContainer,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(12.dp),
            )
          }
        }

        if (BuildConfig.DEBUG) {
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = selectedTab == 0,
              onClick = { selectedTab = 0 },
              shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
              Text("AURA Link")
            }
            SegmentedButton(
              selected = selectedTab == 1,
              onClick = { selectedTab = 1 },
              shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
              Text("Developer API")
            }
          }
        }

        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
          Text("Downloaded models", style = MaterialTheme.typography.titleMedium)
          if (models.isEmpty()) TextButton(onClick = choose) { Text("Download a model first") }
          models.forEach { item -> Choice(item.name, model == item) { model = item } }

          if (selectedTab == 0) {
            // AURA Link (WhatsApp Web style)
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant,
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Open on your computer", style = MaterialTheme.typography.labelMedium)
                Text("aura.hawkfranklin.eu", style = MaterialTheme.typography.titleMedium)
                Text(
                  "Scan the QR code shown in your browser. Prompts and replies travel directly over an encrypted connection.",
                  style = MaterialTheme.typography.bodySmall,
                )
              }
            }

            if (phoneBusy) Text("Wait for your phone conversation to finish.")
            if (permissionNotice)
              Text("Enable notifications in Android settings so Stop is always available.")

            Button(
              modifier = Modifier.fillMaxWidth(),
              enabled = !phoneBusy && model != null,
              onClick = { showQrScanner = true },
            ) {
              Text("Scan QR code")
            }

            OutlinedTextField(
              value = manualCode,
              onValueChange = {
                manualCode = it
                codeError = null
              },
              label = { Text("Or enter 6-character code") },
              singleLine = true,
              isError = codeError != null,
              supportingText = codeError?.let { err -> { Text(err) } },
              modifier = Modifier.fillMaxWidth(),
            )

            OutlinedButton(
              modifier = Modifier.fillMaxWidth(),
              enabled = !phoneBusy && model != null && manualCode.trim().isNotEmpty(),
              onClick = {
                val target = LinkTarget.parse(manualCode)
                if (target == null) {
                  codeError = "Enter the 6-character code or aura-link:// URI from aura.hawkfranklin.eu."
                } else {
                  launchLinkWithPermission(requireNotNull(model), target)
                }
              },
            ) {
              Text("Connect with code")
            }
          } else {
            // Developer API (Existing local HTTPS + bridge.py)
            Text(
              "Use a downloaded model with OpenAI-compatible tools or the local desktop bridge over Wi-Fi or hotspot."
            )
            Text("Network interface", style = MaterialTheme.typography.titleMedium)
            networks.forEach { item -> Choice(item.label, network == item) { network = item } }
            if (networks.isEmpty()) Text("No private Wi-Fi or hotspot address found.")
            TextButton(onClick = { refresh++ }) { Text("Refresh networks and models") }
            Text(
              "The computer you approve can send prompts and keep replies. Desktop chats stay out of phone history and OpenRouter. Sharing pauses local chat, resets its model context and uses battery. Stop anytime from the notification."
            )
            if (phoneBusy) Text("Wait for your phone conversation to finish.")
            if (permissionNotice)
              Text("Enable notifications in Android settings so Stop is always available.")
            Button(
              modifier = Modifier.fillMaxWidth(),
              enabled = !phoneBusy && model != null && network != null,
              onClick = {
                if (
                  Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                      PackageManager.PERMISSION_GRANTED
                )
                  permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else start(requireNotNull(model), requireNotNull(network))
              },
            ) {
              Text("Start local API sharing")
            }
          }
        }
      }
      TextButton(onClick = dismiss) { Text(if (state.active) "Hide controls" else "Close") }
    }
  }
}

@Composable
private fun Choice(label: String, selected: Boolean, select: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clickable(onClick = select).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected, null)
    Text(label, Modifier.padding(start = 12.dp))
  }
}
