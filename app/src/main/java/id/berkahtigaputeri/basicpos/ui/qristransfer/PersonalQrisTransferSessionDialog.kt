package id.berkahtigaputeri.basicpos.ui.qristransfer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import id.berkahtigaputeri.basicpos.domain.model.PersonalQrisTransferSessionState
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusIndicator
import id.berkahtigaputeri.basicpos.ui.components.BerkahPosStatusTone

@Composable
fun PersonalQrisTransferSessionDialog(
    sessionManager: PersonalQrisTransferSessionManager,
    onRequestNewQr: () -> Unit,
    onDismiss: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val snapshot by sessionManager.state.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner, sessionManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                sessionManager.onApplicationStopped()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sessionManager.invalidate()
        }
    }

    val activeQr = if (snapshot.state == PersonalQrisTransferSessionState.ACTIVE) {
        sessionManager.activeQrBitmap()
    } else {
        null
    }

    AlertDialog(
        onDismissRequest = {
            sessionManager.invalidate()
            onDismiss()
        },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("QRIS Transfer sementara", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (snapshot.state) {
                    PersonalQrisTransferSessionState.ACTIVE -> {
                        if (activeQr != null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Image(
                                    bitmap = activeQr.asImageBitmap(),
                                    contentDescription = "QR penerimaan sementara",
                                    modifier = Modifier.fillMaxWidth().padding(12.dp).size(248.dp)
                                        .testTag("personal-qris-transfer-session-qr")
                                )
                            }
                            BerkahPosStatusIndicator(
                                label = "Berlaku selama ${formatRemainingTime(snapshot.remainingTimeMillis)}",
                                tone = BerkahPosStatusTone.Warning,
                                modifier = Modifier.testTag("personal-qris-transfer-session-countdown")
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.errorContainer
                            ) {
                                Text(
                                    "Batas empat menit ini merupakan pengaman lokal BERKAH POS, bukan bukti masa berlaku dari penyedia. Pemindaian QR juga tidak mengonfirmasi bahwa transfer telah diterima.",
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        } else {
                            Text("Sesi QR telah kedaluwarsa.")
                        }
                    }

                    PersonalQrisTransferSessionState.EXPIRED -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                "Sesi QR penerimaan telah kedaluwarsa. Buat QR penerimaan baru melalui aplikasi resmi penyedia pembayaran sebelum memindai kembali.",
                                modifier = Modifier.padding(12.dp)
                                    .testTag("personal-qris-transfer-session-expired"),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }

                    PersonalQrisTransferSessionState.INVALIDATED -> {
                        Text(
                            "Sesi QR telah dibatalkan. Buat QR penerimaan baru melalui aplikasi resmi penyedia pembayaran untuk melanjutkan."
                        )
                    }

                    PersonalQrisTransferSessionState.IDLE,
                    PersonalQrisTransferSessionState.CAPTURED -> {
                        Text("Menyiapkan sesi QR penerimaan sementara.")
                    }
                }
            }
        },
        confirmButton = {
            if (snapshot.state == PersonalQrisTransferSessionState.EXPIRED ||
                snapshot.state == PersonalQrisTransferSessionState.INVALIDATED
            ) {
                TextButton(onClick = onRequestNewQr) {
                    Text("Pindai QR baru")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                sessionManager.invalidate()
                onDismiss()
            }) {
                Text("Tutup")
            }
        }
    )
}

private fun formatRemainingTime(remainingMillis: Long): String {
    val totalSeconds = (remainingMillis + 999L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d".format(java.util.Locale.ROOT, minutes, seconds)
}
