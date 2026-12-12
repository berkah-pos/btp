package id.berkahtigaputeri.basicpos.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppPrivacyPolicyTest {
    private val disclosure = inAppPrivacyPolicyParagraphs("+6288298980621").joinToString("\n")

    @Test
    fun describesPlaintextJsonBackupAndUserResponsibilities() {
        assertTrue(disclosure.contains("file JSON"))
        assertTrue(disclosure.contains("tidak mengenkripsi"))
        assertTrue(disclosure.contains("tidak meminta kata sandi backup"))
        assertTrue(disclosure.contains("tidak menyediakan pemulihan kata sandi"))
        assertTrue(disclosure.contains("25 MiB"))
        assertTrue(disclosure.contains("dapat membaca atau mengubah"))
        assertTrue(disclosure.contains("lokasi atau layanan penyimpanan yang dipercaya"))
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
        assertTrue(disclosure.contains("gambar QR disimpan terpisah"))
        assertTrue(disclosure.contains("tidak termasuk file JSON"))
        assertTrue(disclosure.contains("pilihan tema terang/gelap tidak termasuk file JSON"))
        assertTrue(disclosure.contains("byte atau salinan isi file CSV asli tidak disimpan"))
        assertFalse(disclosure.contains("impor CSV melalui pemilih dokumen"))
        assertTrue(disclosure.contains("tidak menghubungi API bank/penyedia pembayaran"))
    }

    @Test
    fun preservesSupportedLegacyRestoreDisclosure() {
        assertTrue(disclosure.contains("versi 2 sampai 8"))
        assertTrue(disclosure.contains("dipulihkan sebagai PAID"))
    }
}
