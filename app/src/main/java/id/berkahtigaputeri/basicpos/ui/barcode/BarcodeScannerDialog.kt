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
import androidx.compose.runtime.saveable.rememberSaveable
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
import id.berkahtigaputeri.basicpos.ui.shared.applicationSettingsIntent
import id.berkahtigaputeri.basicpos.ui.shared.shouldOpenApplicationSettings
import id.berkahtigaputeri.basicpos.ui.shared.shouldShowPermissionRationale
import id.berkahtigaputeri.basicpos.ui.shared.rotateLuminance
import id.berkahtigaputeri.basicpos.ui.shared.shutdownAfterReaderReset
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local camera barcode reader. CameraX supplies YUV frames and ZXing decodes them on-device.
 * One result is delivered per scanner session to prevent duplicate cart additions.
 */
@Composable
fun BarcodeScannerDialog(
    onBarcodeDetected: (String) -> Unit,
    onDismiss: () -> Unit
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
    var cameraPermissionRequestMade by rememberSaveable { mutableStateOf(false) }
    var cameraPermissionPermanentlyDenied by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        cameraPermissionPermanentlyDenied = !granted && shouldOpenApplicationSettings(
            requestWasMade = cameraPermissionRequestMade,
            shouldShowRationale = context.shouldShowPermissionRationale(Manifest.permission.CAMERA)
        )
        if (granted) {
            cameraError = null
            cameraPermissionPermanentlyDenied = false
        } else {
            cameraError = "Izin kamera diperlukan untuk memindai barcode."
        }
    }
    val applicationSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasCameraPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCameraPermission) {
            cameraPermissionPermanentlyDenied = false
            cameraError = null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pindai barcode") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasCameraPermission) {
                    BarcodeCameraPreview(
                        lifecycleOwner = lifecycleOwner,
                        onBarcodeDetected = onBarcodeDetected,
                        onError = { cameraError = it }
                    )
                    Text(
                        "Arahkan barcode produk ke dalam bingkai. Pemindaian diproses langsung di perangkat.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Text(
                        if (cameraPermissionPermanentlyDenied) {
                            "Izin kamera tidak dapat diminta lagi dari dialog ini. Buka Pengaturan aplikasi untuk mengaktifkannya, atau masukkan kode secara manual pada kolom Barcode."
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
                    if (cameraPermissionPermanentlyDenied) {
                        applicationSettingsLauncher.launch(context.applicationSettingsIntent())
                    } else {
                        cameraPermissionRequestMade = true
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                }) {
                    Text(
                        if (cameraPermissionPermanentlyDenied) {
                            "Buka Pengaturan aplikasi"
                        } else {
                            "Izinkan kamera"
                        }
                    )
                }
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
    onError: (String) -> Unit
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
        val acceptingFrames = AtomicBoolean(true)
        val errorReported = AtomicBoolean(false)
        val readerLock = Any()
        var luminanceBuffer: ByteArray? = null
        var rotationBuffer: ByteArray? = null
        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(
                        BarcodeFormat.EAN_13,
                        BarcodeFormat.EAN_8,
                        BarcodeFormat.UPC_A,
                        BarcodeFormat.UPC_E,
                        BarcodeFormat.CODE_128,
                        BarcodeFormat.CODE_39,
                        BarcodeFormat.ITF
                    ),
                    DecodeHintType.TRY_HARDER to true
                )
            )
        }
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var previewUseCase: Preview? = null
        var analysisUseCase: ImageAnalysis? = null

        providerFuture.addListener({
            if (!disposed.get()) {
                try {
                    val cameraProvider = providerFuture.get()
                    provider = cameraProvider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    previewUseCase = preview
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysisUseCase = analysis

                    analysis.setAnalyzer(executor) { imageProxy ->
                        try {
                            if (acceptingFrames.get() && !disposed.get() && !delivered.get()) {
                                val frame = imageProxy.toBarcodeFrame(luminanceBuffer, rotationBuffer)
                                if (frame != null) {
                                    luminanceBuffer = frame.luminanceBuffer
                                    rotationBuffer = frame.rotationBuffer
                                    val value = synchronized(readerLock) {
                                        if (!acceptingFrames.get() || disposed.get()) {
                                            null
                                        } else {
                                            try {
                                                reader.decodeWithState(frame.bitmap).text
                                            } catch (_: NotFoundException) {
                                                null
                                            } catch (_: ChecksumException) {
                                                null
                                            } catch (_: FormatException) {
                                                null
                                            } finally {
                                                reader.reset()
                                            }
                                        }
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
            acceptingFrames.set(false)
            analysisUseCase?.clearAnalyzer()
            provider?.let { cameraProvider ->
                previewUseCase?.let { cameraProvider.unbind(it) }
                analysisUseCase?.let { cameraProvider.unbind(it) }
            }
            executor.shutdownAfterReaderReset(readerLock) {
                reader.reset()
            }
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
private data class BarcodeFrame(
    val bitmap: BinaryBitmap,
    val luminanceBuffer: ByteArray,
    val rotationBuffer: ByteArray?
)

/**
 * Converts the CameraX Y plane into ZXing's required contiguous byte-array format.
 * The analyzer is single-threaded, so its two frame buffers can be safely reused.
 */
private fun ImageProxy.toBarcodeFrame(
    reusableLuminance: ByteArray?,
    reusableRotation: ByteArray?
): BarcodeFrame? {
    val plane = planes.firstOrNull() ?: return null
    val frameWidth = width
    val frameHeight = height
    if (frameWidth <= 0 || frameHeight <= 0) return null

    val requiredSize = frameWidth * frameHeight
    if (requiredSize <= 0) return null
    val buffer = plane.buffer.duplicate()
    val basePosition = buffer.position()
    val bufferLimit = buffer.limit()
    val luminance = reusableLuminance?.takeIf { it.size == requiredSize }
        ?: ByteArray(requiredSize)

    for (row in 0 until frameHeight) {
        val rowStart = basePosition + row * plane.rowStride
        for (column in 0 until frameWidth) {
            val index = rowStart + column * plane.pixelStride
            if (index < basePosition || index >= bufferLimit) return null
            luminance[row * frameWidth + column] = buffer.get(index)
        }
    }

    val rotated = rotateLuminance(
        data = luminance,
        width = frameWidth,
        height = frameHeight,
        rotationDegrees = imageInfo.rotationDegrees,
        reusableOutput = reusableRotation
    )
    val retainedRotationBuffer = if (rotated.bytes === luminance) {
        reusableRotation
    } else {
        rotated.bytes
    }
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
    return BarcodeFrame(
        bitmap = BinaryBitmap(HybridBinarizer(source)),
        luminanceBuffer = luminance,
        rotationBuffer = retainedRotationBuffer
    )
}

