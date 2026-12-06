package id.berkahtigaputeri.basicpos.ui.barcode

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.ChecksumException
import com.google.zxing.DecodeHintType
import com.google.zxing.FormatException
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local camera barcode reader. CameraX supplies YUV frames and ZXing decodes them on-device.
 * One result is delivered per scanner session to prevent duplicate cart additions.
 */
@Composable
fun BarcodeScannerDialog(
    onBarcodeDetected: (String) -> Unit,
    onDismiss: () -> Unit,
    qrOnly: Boolean = false
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) cameraError = "Izin kamera diperlukan untuk memindai barcode."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (qrOnly) "Pindai QR undangan terminal" else "Pindai barcode") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasCameraPermission) {
                    BarcodeCameraPreview(
                        lifecycleOwner = lifecycleOwner,
                        onBarcodeDetected = onBarcodeDetected,
                        onError = { cameraError = it },
                        qrOnly = qrOnly
                    )
                    Text(
                        if (qrOnly) {
                            "Arahkan QR undangan resmi Owner ke dalam bingkai. Kunci perangkat dibuat di Android Keystore sebelum undangan dikirim."
                        } else {
                            "Arahkan barcode produk ke dalam bingkai. Pemindaian diproses langsung di perangkat."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Text(
                        if (qrOnly) {
                            "Izinkan akses kamera untuk memindai QR undangan terminal."
                        } else {
                            "Izinkan akses kamera untuk membaca barcode. Anda juga dapat memasukkan kode secara manual pada kolom Barcode."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                cameraError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (!hasCameraPermission) {
                Button(onClick = {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }) { Text("Izinkan kamera") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

@Composable
private fun BarcodeCameraPreview(
    lifecycleOwner: LifecycleOwner,
    onBarcodeDetected: (String) -> Unit,
    onError: (String) -> Unit,
    qrOnly: Boolean
) {
    val context = LocalContext.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }

    DisposableEffect(lifecycleOwner, previewView) {
        val executor = Executors.newSingleThreadExecutor()
        val delivered = AtomicBoolean(false)
        val disposed = AtomicBoolean(false)
        val errorReported = AtomicBoolean(false)
        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to if (qrOnly) {
                        listOf(BarcodeFormat.QR_CODE)
                    } else {
                        listOf(
                            BarcodeFormat.EAN_13,
                            BarcodeFormat.EAN_8,
                            BarcodeFormat.UPC_A,
                            BarcodeFormat.UPC_E,
                            BarcodeFormat.CODE_128,
                            BarcodeFormat.CODE_39,
                            BarcodeFormat.ITF
                        )
                    },
                    DecodeHintType.TRY_HARDER to true
                )
            )
        }
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null

        providerFuture.addListener({
            if (!disposed.get()) {
                try {
                    val cameraProvider = providerFuture.get()
                    provider = cameraProvider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy ->
                        try {
                            if (!disposed.get() && !delivered.get()) {
                                val bitmap = imageProxy.toBarcodeBitmap()
                                if (bitmap != null) {
                                    val value = try {
                                        reader.decodeWithState(bitmap).text
                                    } catch (_: NotFoundException) {
                                        null
                                    } catch (_: ChecksumException) {
                                        null
                                    } catch (_: FormatException) {
                                        null
                                    } finally {
                                        reader.reset()
                                    }
                                    if (
                                        value != null &&
                                        value.isNotBlank() &&
                                        delivered.compareAndSet(false, true)
                                    ) {
                                        mainExecutor.execute {
                                            if (!disposed.get()) onBarcodeDetected(value)
                                        }
                                    }
                                }
                            }
                        } catch (error: Exception) {
                            if (!disposed.get() && errorReported.compareAndSet(false, true)) {
                                mainExecutor.execute {
                                    if (!disposed.get()) {
                                        onError(
                                            error.message
                                                ?: "Pemindai mengalami kendala. Coba buka pemindai kembali."
                                        )
                                    }
                                }
                            }
                        } finally {
                            imageProxy.close()
                        }
                    }

                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                } catch (error: Exception) {
                    if (!disposed.get()) {
                        onError(
                            error.message ?: "Kamera tidak dapat diaktifkan pada perangkat ini."
                        )
                    }
                }
            }
        }, mainExecutor)

        onDispose {
            disposed.set(true)
            provider?.unbindAll()
            reader.reset()
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
    )
}

/**
 * Converts only the Y (luminance) plane, respecting CameraX row/pixel strides, then applies
 * the frame rotation before handing it to ZXing's YUV luminance source.
 */
private fun ImageProxy.toBarcodeBitmap(): BinaryBitmap? {
    val plane = planes.firstOrNull() ?: return null
    val frameWidth = width
    val frameHeight = height
    if (frameWidth <= 0 || frameHeight <= 0) return null

    val buffer = plane.buffer.duplicate()
    val basePosition = buffer.position()
    val bufferLimit = buffer.limit()
    val luminance = ByteArray(frameWidth * frameHeight)

    for (row in 0 until frameHeight) {
        val rowStart = basePosition + row * plane.rowStride
        for (column in 0 until frameWidth) {
            val index = rowStart + column * plane.pixelStride
            if (index >= bufferLimit) return null
            luminance[row * frameWidth + column] = buffer.get(index)
        }
    }

    val rotated = rotateLuminance(
        data = luminance,
        width = frameWidth,
        height = frameHeight,
        rotationDegrees = imageInfo.rotationDegrees
    )
    val source = PlanarYUVLuminanceSource(
        rotated.bytes,
        rotated.width,
        rotated.height,
        0,
        0,
        rotated.width,
        rotated.height,
        false
    )
    return BinaryBitmap(HybridBinarizer(source))
}

private data class RotatedLuminance(
    val bytes: ByteArray,
    val width: Int,
    val height: Int
)

private fun rotateLuminance(
    data: ByteArray,
    width: Int,
    height: Int,
    rotationDegrees: Int
): RotatedLuminance =
    when (rotationDegrees.mod(360)) {
        0 -> RotatedLuminance(data, width, height)
        90 -> {
            val rotated = ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[x * height + (height - 1 - y)] = data[y * width + x]
                }
            }
            RotatedLuminance(rotated, height, width)
        }
        180 -> {
            val rotated = ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[(height - 1 - y) * width + (width - 1 - x)] =
                        data[y * width + x]
                }
            }
            RotatedLuminance(rotated, width, height)
        }
        270 -> {
            val rotated = ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[(width - 1 - x) * height + y] = data[y * width + x]
                }
            }
            RotatedLuminance(rotated, height, width)
        }
        else -> RotatedLuminance(data, width, height)
    }
