package id.berkahtigaputeri.basicpos.data.backup

import android.net.Uri
import java.io.File

private const val BACKUP_TEST_PASSWORD = "BerkahPOS-Test-Backup-2026"

/**
 * Creates a plaintext legacy-JSON fixture from a real encrypted v10 export.
 * The fixture is intentionally plaintext so each test can mutate the JSON and
 * exercise backward-compatible restore/preflight behavior.
 */
internal suspend fun exportPlaintextJsonFixture(
    service: PosBackupService,
    file: File
) {
    val password = BACKUP_TEST_PASSWORD.toCharArray()
    service.exportTo(Uri.fromFile(file), password)
    val envelope = file.readBytes()
    val plaintext = try {
        PosBackupEncryption.decrypt(envelope, BACKUP_TEST_PASSWORD.toCharArray())
    } finally {
        envelope.fill(0)
    }
    try {
        file.writeBytes(plaintext)
    } finally {
        plaintext.fill(0)
    }
}
