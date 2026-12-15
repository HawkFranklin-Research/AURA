package com.hawkfranklin.aura.ui.hotspot

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.hawkfranklin.aura.hotspot.LinkTarget
import java.util.concurrent.Executors

@Composable
fun QrScannerDialog(
  onScanned: (LinkTarget) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var hasPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  val launcher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasPermission = granted
    }
  LaunchedEffect(Unit) {
    if (!hasPermission) launcher.launch(Manifest.permission.CAMERA)
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    val dialogView = LocalView.current
    DisposableEffect(dialogView) {
      val prev = dialogView.keepScreenOn
      dialogView.keepScreenOn = true
      onDispose { dialogView.keepScreenOn = prev }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text("Scan AURA Link QR", style = MaterialTheme.typography.titleLarge)
          TextButton(onClick = onDismiss) { Text("Cancel") }
        }

        if (!hasPermission) {
          Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Text("Camera permission is needed to scan the QR code on aura.hawkfranklin.eu.")
              Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                Text("Allow camera")
              }
            }
          }
        } else {
          Box(Modifier.weight(1f).fillMaxWidth()) {
            val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
            var found by remember { mutableStateOf(false) }

            DisposableEffect(Unit) {
              onDispose { analyzerExecutor.shutdown() }
            }

            AndroidView(
              modifier = Modifier.fillMaxSize(),
              factory = { ctx ->
                val previewView = PreviewView(ctx)
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener(
                  {
                    val cameraProvider = cameraProviderFuture.get()
                    val preview =
                      Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                      }
                    val reader =
                      MultiFormatReader().apply {
                        setHints(
                          mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
                        )
                      }
                    val analysis =
                      ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { imageAnalysis ->
                          imageAnalysis.setAnalyzer(analyzerExecutor) { image ->
                            if (!found) {
                              val text = decodeQrFromYuv(reader, image)
                              val target = text?.let { LinkTarget.parse(it) }
                              if (target != null) {
                                found = true
                                previewView.post { onScanned(target) }
                              }
                            }
                            image.close()
                          }
                        }
                    runCatching {
                      cameraProvider.unbindAll()
                      cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                      )
                    }
                  },
                  ContextCompat.getMainExecutor(ctx),
                )
                previewView
              },
            )

            Box(
              Modifier.size(240.dp)
                .align(Alignment.Center)
                .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp))
            )

            Surface(
              modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
              shape = RoundedCornerShape(16.dp),
              color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
            ) {
              Text(
                "Point at the QR code shown on aura.hawkfranklin.eu",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          }
        }
      }
    }
  }
}

private fun decodeQrFromYuv(reader: MultiFormatReader, image: ImageProxy): String? {
  val plane = image.planes.firstOrNull() ?: return null
  val buffer = plane.buffer
  val data = ByteArray(buffer.remaining())
  buffer.get(data)
  val source =
    PlanarYUVLuminanceSource(
      data,
      plane.rowStride,
      image.height,
      0,
      0,
      image.width,
      image.height,
      false,
    )
  return runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text }
    .also { reader.reset() }
    .getOrNull()
}
