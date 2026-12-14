package id.berkahtigaputeri.basicpos.data.printer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EscPosTestReceiptEncoderTest {
    @Test
    fun testReceiptStartsWithPrinterInitializationAndContainsTestLabel() {
        val bytes = EscPosTestReceiptEncoder.encode()

        assertArrayEquals(byteArrayOf(0x1B.toByte(), 0x40.toByte()), bytes.take(2).toByteArray())
        val text = bytes.toString(Charsets.US_ASCII)
        assertTrue(text.contains("BERKAH POS"))
        assertTrue(text.contains("TES CETAK PRINTER"))
        assertTrue(text.contains("Bluetooth Classic / ESC-POS"))
        assertTrue(text.contains("Printer berhasil menerima data."))
    }

    @Test
    fun testReceiptEndsWithPaperFeedLines() {
        val bytes = EscPosTestReceiptEncoder.encode()

        assertArrayEquals(
            byteArrayOf(0x0A.toByte(), 0x0A.toByte(), 0x0A.toByte()),
            bytes.takeLast(3).toByteArray()
        )
    }
}
