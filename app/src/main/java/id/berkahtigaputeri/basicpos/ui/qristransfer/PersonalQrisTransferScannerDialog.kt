package id.berkahtigaputeri.basicpos.ui.qristransfer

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
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
import id.berkahtigaputeri.basicpos.data.qristransfer.EmvQrisTransferParser
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSession
import id.berkahtigaputeri.basicpos.ui.shared.applicationSettingsIntent
import id.berkahtigaputeri.basicpos.ui.shared.shouldOpenApplicationSettings
import id.berkahtigaputeri.basicpos.ui.shared.shouldShowPermissionRationale
import id.berkahtigaputeri.basicpos.ui.shared.rotateLuminance
import id.berkahtigaputeri.basicpos.ui.shared.shutdownAfterReaderReset
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Scanner for a newly generated receiving QR. The cashier must attest to its freshness
 * before the CameraX preview is created. This is a manual attestation, not an independent
 * verification of the source QR's BRImo generation timestamp.
 */
@Composable
fun PersonalQrisTransferScannerDialog(
    expectedAmountRupiah: Long,
    pendingTransactionId: Long?,
    sessionManager: PersonalQrisTransferSessionManager,
    onSessionActivated: (PersonalQrisTransferSession) -> Unit,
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
    var scannerMessage by remember { mutableStateOf<String?>(null) }
    var hasFreshQrAttestation by remember { mutableStateOf(false) }
    var canStartCapture by remember { mutableStateOf(false) }
    val sessionHandedOff = remember(sessionManager, pendingTransactionId) {
        AtomicBoolean(false)
    }

    LaunchedEffect(sessionManager, pendingTransactionId) {
        canStartCapture = sessionManager.prepareForNewCapture(pendingTransactionId)
    }

    DisposableEffect(lifecycleOwner, sessionManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                hasFreshQrAttestation = false
                canStartCapture = false
                // Covers parser validation and bitmap generation before the session
                // dialog is displayed. Reopening the scanner is required after ON_STOP.
                sessionManager.onApplicationStopped()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // Parent-driven removal is also an explicit scanner closure. Preserve the
            // session only when it was deliberately handed to the active-session UI.
            if (!sessionHandedOff.get()) {
                sessionManager.invalidate()
            }
        }
    }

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
        scannerMessage = if (granted) {
            cameraPermissionPermanentlyDenied = false
            null
        } else {
            "Izin kamera diperlukan untuk memindai QRIS Transfer."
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
            scannerMessage = null
        }
    }

    val validConfiguration = expectedAmountRupiah > 0L &&
        (pendingTransactionId == null || pendingTransactionId > 0L)
    val attestationText =
        "I confirm that this receiving QR was newly generated in BRImo within the last 30 seconds."

    val dismissScanner = {
        // User-initiated closure invalidates any partial or active temporary session.
        // Successful capture invokes the original callback directly to hand off to the
        // session presentation without invalidating the newly activated session.
        sessionManager.invalidate()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = dismissScanner,
        title = { Text("Pindai QRIS Transfer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "1. Buka BRImo pada ponsel pemilik rekening penerima.\n" +
                        "2. Buat QRIS Transfer penerimaan yang baru.\n" +
                        "3. Atur nominal agar sama dengan tagihan POS.\n" +
                        "4. Arahkan QR ke kamera BERKAH POS.\n" +
                        "5. BERKAH POS akan memvalidasi struktur QR dan nominalnya.",
                    style = MaterialTheme.typography.bodyMedium
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = hasFreshQrAttestation,
                        onCheckedChange = { hasFreshQrAttestation = it },
                        modifier = Modifier.testTag("personal-qris-transfer-freshness-attestation")
                    )
                    Text(attestationText, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "Konfirmasi ini merupakan pernyataan manual kasir. BERKAH POS tidak memverifikasi waktu pembuatan QR di BRImo.",
                    style = MaterialTheme.typography.bodySmall
                )

                when {
                    !validConfiguration -> Text(
                        "Nominal tagihan atau transaksi tertunda tidak valid.",
                        color = MaterialTheme.colorScheme.error
                    )
                    !hasFreshQrAttestation -> Text(
                        "Konfirmasikan kesegaran QR sebelum mengaktifkan kamera.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    !canStartCapture -> Text(
                        "Sesi QR sebelumnya masih aktif atau belum dapat dibuka kembali. Tutup sesi aktif, lalu buka pemindai lagi.",
                        color = MaterialTheme.colorScheme.error
                    )
                    !hasCameraPermission && cameraPermissionPermanentlyDenied -> Text(
                        "Izin kamera tidak dapat diminta lagi dari dialog ini. Buka Pengaturan aplikasi > Izin untuk mengaktifkan kamera.",
                        color = MaterialTheme.colorScheme.error
                    )
                    hasCameraPermission -> {
                        PersonalQrisTransferCameraPreview(
                            lifecycleOwner = lifecycleOwner,
                            expectedAmountRupiah = expectedAmountRupiah,
                            sessionManager = sessionManager,
                            onSessionActivated = { session ->
                                sessionHandedOff.set(true)
                                onSessionActivated(session)
                            },
                            onInvalidQr = {
                                scannerMessage =
                                    "QR tidak valid atau nominalnya tidak sama dengan tagihan POS. Silakan pindai QR yang benar."
                            },
                            onCameraError = {
                                scannerMessage = it
                            },
                            onDismiss = onDismiss
                        )
                        Text(
                            "Pemindaian diproses secara lokal. QR ini belum membuktikan bahwa transfer telah diterima.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    else -> Text(
                        "Izinkan akses kamera untuk membaca QRIS Transfer. Kamera hanya digunakan selama pemindai terbuka.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                scannerMessage?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (validConfiguration && hasFreshQrAttestation &&
                canStartCapture && !hasCameraPermission
            ) {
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
            TextButton(onClick = dismissScanner) {
                Text("Tutup")
            }
        }
    )
}

@Composable
private fun PersonalQrisTransferCameraPreview(
    lifecycleOwner: LifecycleOwner,
    expectedAmountRupiah: Long,
    sessionManager: PersonalQrisTransferSessionManager,
    onSessionActivated: (PersonalQrisTransferSession) -> Unit,
    onInvalidQr: () -> Unit,
    onCameraError: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }

    val currentOnSessionActivated by rememberUpdatedState(onSessionActivated)
    val currentOnInvalidQr by rememberUpdatedState(onInvalidQr)
    val currentOnCameraError by rememberUpdatedState(onCameraError)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    DisposableEffect(
        lifecycleOwner,
        previewView,
        expectedAmountRupiah,
        sessionManager
    ) {
        val analyzerExecutor = Executors.newSingleThreadExecutor()
        val disposed = AtomicBoolean(false)
        val acceptingFrames = AtomicBoolean(true)
        val sessionDelivered = AtomicBoolean(false)
        val invalidQrReported = AtomicBoolean(false)
        val cameraErrorReported = AtomicBoolean(false)
        val readerLock = Any()
        var luminanceBuffer: ByteArray? = null
        var rotationBuffer: ByteArray? = null
        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true
                )
            )
        }
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var cameraProvider: ProcessCameraProvider? = null
        var previewUseCase: Preview? = null
        var analysisUseCase: ImageAnalysis? = null

        providerFuture.addListener({
            if (!disposed.get()) {
                try {
                    val provider = providerFuture.get()
                    if (disposed.get()) return@addListener
                    cameraProvider = provider

                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    previewUseCase = preview
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysisUseCase = analysis

                    analysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                        try {
                            if (acceptingFrames.get() && !disposed.get() && !sessionDelivered.get()) {
                                val frame = imageProxy.toQrFrame(luminanceBuffer, rotationBuffer)
                                if (frame != null) {
                                    luminanceBuffer = frame.luminanceBuffer
                                    rotationBuffer = frame.rotationBuffer
                                    val decodedPayload = synchronized(readerLock) {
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
                                        !decodedPayload.isNullOrBlank() &&
                                        !disposed.get() &&
                                        !sessionDelivered.get()
                                    ) {
                                        val validation = EmvQrisTransferParser.parse(
                                            payload = decodedPayload,
                                            expectedAmountRupiah = expectedAmountRupiah
                                        )

                                        if (validation.isValid) {
                                            if (sessionDelivered.compareAndSet(false, true)) {
                                                val activated = sessionManager.captureValidatedPayload(
                                                    payload = decodedPayload,
                                                    expectedAmountRupiah = expectedAmountRupiah
                                                )
                                                val session = sessionManager.currentSession
                                                mainExecutor.execute {
                                                    if (!disposed.get()) {
                                                        if (activated && session != null) {
                                                            currentOnSessionActivated(session)
                                                        } else {
                                                            currentOnCameraError(
                                                                "Sesi QR tidak dapat diaktifkan. Tutup pemindai lalu pindai QR baru."
                                                            )
                                                        }
                                                        currentOnDismiss()
                                                    }
                                                }
                                            }
                                        } else if (
                                            invalidQrReported.compareAndSet(false, true)
                                        ) {
                                            mainExecutor.execute {
                                                if (!disposed.get()) currentOnInvalidQr()
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            if (cameraErrorReported.compareAndSet(false, true)) {
                                mainExecutor.execute {
                                    if (!disposed.get()) {
                                        currentOnCameraError(
                                            "Pemindai QR mengalami kendala. Tutup lalu buka kembali pemindai."
                                        )
                                    }
                                }
                            }
                        } finally {
                            imageProxy.close()
                        }
                    }

                    if (!disposed.get()) {
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    }
                } catch (_: Exception) {
                    if (!disposed.get() && cameraErrorReported.compareAndSet(false, true)) {
                        currentOnCameraError(
                            "Kamera tidak dapat diaktifkan. Periksa izin kamera lalu coba kembali."
                        )
                    }
                }
            }
        }, mainExecutor)

        onDispose {
            disposed.set(true)
            acceptingFrames.set(false)
            analysisUseCase?.clearAnalyzer()
            cameraProvider?.let { provider ->
                // Release only the use cases owned by this dialog.
                previewUseCase?.let { provider.unbind(it) }
                analysisUseCase?.let { provider.unbind(it) }
            }
            analyzerExecutor.shutdownAfterReaderReset(readerLock) {
                reader.reset()
            }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
            .testTag("personal-qris-transfer-camera-preview")
    )
}

/**
 * Converts the Y luminance plane to a ZXing bitmap, respecting CameraX row/pixel strides
 * and the frame rotation. Only QR_CODE is enabled in the reader hints above.
 */
private data class QrScannerFrame(
    val bitmap: BinaryBitmap,
    val luminanceBuffer: ByteArray,
    val rotationBuffer: ByteArray?
)

/**
 * Copies the CameraX Y plane into a contiguous ZXing buffer. Buffers are confined to
 * the single analyzer executor and are reused only after the previous decode completes.
 */
private fun ImageProxy.toQrFrame(
    reusableLuminance: ByteArray?,
    reusableRotation: ByteArray?
): QrScannerFrame? {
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
    return QrScannerFrame(
        bitmap = BinaryBitmap(HybridBinarizer(source)),
        luminanceBuffer = luminance,
        rotationBuffer = retainedRotationBuffer
    )
}

