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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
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
  choose: () -> Unit,
  dismiss: () -> Unit,
) {
  val context = LocalContext.current
  var refresh by remember { mutableIntStateOf(0) }
  var networks by remember { mutableStateOf<List<NetworkBinding>>(emptyList()) }
  var models by remember { mutableStateOf<List<SharedModel>>(emptyList()) }
  var model by remember { mutableStateOf<SharedModel?>(null) }
  var network by remember { mutableStateOf<NetworkBinding?>(null) }
  var loading by remember { mutableStateOf(true) }
  var permissionNotice by remember { mutableStateOf(false) }
  val permission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      permissionNotice = !it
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
  ModalBottomSheet(
    onDismissRequest = dismiss,
    properties =
      ModalBottomSheetProperties(
        securePolicy =
          if (state.invitation.isNotEmpty() || state.approval != null) SecureFlagPolicy.SecureOn
          else SecureFlagPolicy.Inherit
      ),
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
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
            Text("Approve ${approval.peer} only if this code matches the computer.")
            Text(approval.code, style = MaterialTheme.typography.displayMedium)
            Row {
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
          else -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Button(
          onClick = { HotspotController.stop() },
          enabled = !state.stopping,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Stop sharing")
        }
      } else {
        state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Text(
          "Use a downloaded model from your computer over trusted Wi-Fi or your phone’s hotspot. Connect both devices first."
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
          Text("Downloaded models", style = MaterialTheme.typography.titleMedium)
          if (models.isEmpty()) TextButton(onClick = choose) { Text("Download a model first") }
          models.forEach { item -> Choice(item.name, model == item) { model = item } }
          Text("Network interface", style = MaterialTheme.typography.titleMedium)
          networks.forEach { item -> Choice(item.label, network == item) { network = item } }
          if (networks.isEmpty()) Text("No private Wi-Fi or hotspot address found.")
          TextButton(onClick = { refresh++ }) { Text("Refresh networks and models") }
          Text(
            "The computer you approve can send prompts and keep replies. Desktop chats stay out of phone history and OpenRouter. Sharing pauses local chat, resets its model context and uses battery. Recent text can be restored, but images and audio must be sent again. Stop anytime from the notification."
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
            Text("Start sharing")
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
