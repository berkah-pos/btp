package id.berkahtigaputeri.basicpos.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppPrivacyPolicyTest {
    private val disclosure = inAppPrivacyPolicyParagraphs("+6288298980621").joinToString("\n")

    @Test
    fun describesEncryptedBackupAndLegacyJsonUserResponsibilities() {
        assertTrue(disclosure.contains("file .btpbackup"))
        assertTrue(disclosure.contains("AES-256-GCM"))
        assertTrue(disclosure.contains("tidak disimpan oleh aplikasi"))
        assertTrue(disclosure.contains("tidak dapat dipulihkan"))
        assertTrue(disclosure.contains("25 MiB"))
        assertTrue(disclosure.contains("JSON plaintext dari versi lama"))
        assertTrue(disclosure.contains("Simpan file backup dan kata sandi secara terpisah pada lokasi tepercaya"))
    }

    @Test
    fun listsAllCurrentBackupCollectionsAndLocalPreferences() {
        listOf(
            "profil toko",
            "kategori",
            "produk",
            "transaksi",
            "pembelian",
            "beban operasional",
            "penyesuaian persediaan",
            "retur",
            "batch statement QRIS",
            "entri statement QRIS",
            "catatan rekonsiliasi",
            "ambang stok rendah"
        ).forEach { category ->
            assertTrue("Missing backup data category: $category", disclosure.contains(category))
        }
    }

    @Test
    fun identifiesExcludedMerchantQrisConfigurationAndOriginalCsvBytes() {
        assertTrue(disclosure.contains("gambar QR") && disclosure.contains("tidak termasuk file JSON"))
        assertTrue(disclosure.contains("tidak termasuk file JSON"))
        assertTrue(disclosure.contains("pilihan tema terang/gelap tidak termasuk file JSON"))
        assertTrue(disclosure.contains("byte atau salinan isi file CSV asli tidak disimpan"))
        assertFalse(disclosure.contains("impor CSV melalui pemilih dokumen"))
        assertTrue(disclosure.contains("tidak menghubungi API bank/penyedia pembayaran"))
    }

    @Test
    fun disclosesExplicitLicenceAndProductionUpdateNetworkUseWithoutPosUpload() {
        assertTrue(disclosure.contains("izin INTERNET"))
        assertTrue(disclosure.contains("email dan HWID v2 berupa hash SHA-256"))
        assertTrue(disclosure.contains("mengirim ulang verifikasi/lisensi"))
        assertTrue(disclosure.contains("Permintaan refund dan dukungan"))
        assertTrue(disclosure.contains("model perangkat, versi Android, HWID v2"))
        assertTrue(disclosure.contains("POST"))
        assertTrue(disclosure.contains("memeriksa status lisensi"))
        assertTrue(disclosure.contains("/version.json dan /api/version"))
        assertTrue(disclosure.contains("SHA-256"))
        assertTrue(disclosure.contains("sertifikat penandatangan"))
        assertTrue(disclosure.contains("data operasional POS tidak dikirim"))
    }

    @Test
    fun preservesSupportedLegacyRestoreDisclosure() {
        assertTrue(disclosure.contains("versi 2 sampai 10"))
        assertTrue(disclosure.contains("dipulihkan sebagai PAID"))
        assertTrue(disclosure.contains("schema versi 10"))
        assertTrue(disclosure.contains("PBKDF2-HMAC-SHA256 600.000 iterasi"))
        assertTrue(disclosure.contains("Kata sandi 12–128 karakter"))
    }
}
