package id.berkahtigaputeri.basicpos.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppPrivacyPolicyTest {
    @Test
    fun policyVersionAndDataCategoriesMatchTheCurrentAndroidDataInventory() {
        val policy = inAppPrivacyPolicyParagraphs("+62 812 3456 7890").joinToString("\n")

        val requiredMarkers = listOf(
            "Versi 1.6 — terakhir diperbarui 11 Desember 2026.",
            "Profil usaha:",
            "Katalog dan persediaan:",
            "Penjualan dan pembayaran:",
            "metode dan status pembayaran",
            "referensi serta waktu konfirmasi",
            "Pembelian persediaan:",
            "Beban operasional:",
            "Penyesuaian persediaan dan kehilangan:",
            "Retur penjualan:",
            "nominal pengembalian kas",
            "QRIS Statis:",
            "Statement dan rekonsiliasi QRIS:",
            "hash SHA-256",
            "teks status asli",
            "catatan rekonsiliasi",
            "ambang stok rendah",
            "tema terang/gelap",
            "CameraX dan ZXing",
            "Alur QRIS V1 tetap provider-neutral dan manual-first",
            "adapter BRI serta entri manual",
            "bukan persyaratan checkout QRIS V1",
            "PDF Ringkasan dibuat di direktori cache/reports",
            "content URI FileProvider dengan izin baca sementara",
            "Struk transaksi dapat dibagikan sebagai teks melalui Android Sharesheet",
            "izin Android INTERNET",
            "ACCESS_NETWORK_STATE",
            "tidak mengunggah data POS",
            "tidak menerima callback pembayaran otomatis",
            "schema versi 8",
            "maksimum 25 MB",
            "tidak dienkripsi",
            "pemulihan backup versi 2 sampai 8",
            "Android Auto Backup dan transfer perangkat otomatis dinonaktifkan",
            "URI dokumen sumber tidak dipertahankan",
            "Byte atau salinan isi CSV asli",
            "admin@berkahtigaputeri.co.id"
        )

        requiredMarkers.forEach { marker ->
            assertTrue("Missing privacy policy disclosure marker: $marker", policy.contains(marker))
        }
        assertTrue(policy.contains("Telepon resmi: +62 812 3456 7890."))
    }

    @Test
    fun obsoleteInAppPolicyVersionAndDateAreAbsent() {
        val policy = inAppPrivacyPolicyParagraphs("+62 812 3456 7890").joinToString("\n")

        assertFalse(policy.contains("Versi 1.0"))
        assertFalse(policy.contains("29 November 2026"))
    }
}
