package id.berkahtigaputeri.basicpos.ui.payment

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class LocalQrisImageDecoderTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun largeStaticQrisImageIsSampledAndRemainsReadable() {
        val payload = "https://berkahtigaputeri.co.id/qris-test"
        val sourceFile = createQrImage(width = 2048, height = 2048, payload = payload)

        try {
            val originalBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourceFile.absolutePath, originalBounds)

            val decoded = decodeStaticQrisBitmap(
                imagePath = sourceFile.absolutePath,
                targetWidthPx = 320,
                targetHeightPx = 300
            )

            assertNotNull(decoded)
            val bitmap = requireNotNull(decoded)
            assertTrue(bitmap.width < originalBounds.outWidth)
            assertTrue(bitmap.height < originalBounds.outHeight)
            assertTrue(bitmap.width >= 300)
            assertTrue(bitmap.height >= 300)
            assertEquals(payload, decodeQrPayload(bitmap))
            bitmap.recycle()
        } finally {
            sourceFile.delete()
        }
    }

    @Test
    fun sampledImagePreservesWideSourceAspectRatio() {
        val sourceFile = createQrImage(width = 2048, height = 1024, payload = "BERKAH-POS-ASPECT")

        try {
            val decoded = requireNotNull(
                decodeStaticQrisBitmap(
                    imagePath = sourceFile.absolutePath,
                    targetWidthPx = 480,
                    targetHeightPx = 320
                )
            )
            val sourceRatio = 2048.0 / 1024.0
            val decodedRatio = decoded.width.toDouble() / decoded.height.toDouble()
            assertTrue(abs(sourceRatio - decodedRatio) < 0.02)
            assertEquals("BERKAH-POS-ASPECT", decodeQrPayload(decoded))
            decoded.recycle()
        } finally {
            sourceFile.delete()
        }
    }

    @Test
    fun smallStaticQrisImageKeepsItsSourceResolutionAndRemainsReadable() {
        val payload = "BERKAH-POS-SMALL-QR"
        val sourceFile = createQrImage(width = 256, height = 256, payload = payload)

        try {
            val decoded = requireNotNull(
                decodeStaticQrisBitmap(
                    imagePath = sourceFile.absolutePath,
                    targetWidthPx = 640,
                    targetHeightPx = 600
                )
            )

            assertEquals(256, decoded.width)
            assertEquals(256, decoded.height)
            assertEquals(payload, decodeQrPayload(decoded))
            decoded.recycle()
        } finally {
            sourceFile.delete()
        }
    }

    @Test
    fun malformedImageReturnsNull() {
        val file = File(context.cacheDir, "malformed-qris-image-${System.nanoTime()}.bin")
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5))

        try {
            assertNull(
                decodeStaticQrisBitmap(
                    imagePath = file.absolutePath,
                    targetWidthPx = 320,
                    targetHeightPx = 300
                )
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun invalidTargetDimensionsDoNotDecode() {
        val file = createQrImage(width = 256, height = 256, payload = "TARGET-VALIDATION")
        try {
            assertNull(
                decodeStaticQrisBitmap(
                    imagePath = file.absolutePath,
                    targetWidthPx = 0,
                    targetHeightPx = 300
                )
            )
        } finally {
            file.delete()
        }
    }

    private fun createQrImage(width: Int, height: Int, payload: String): File {
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, width, height)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[y * width + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val file = File(context.cacheDir, "qris-image-${System.nanoTime()}.png")
        FileOutputStream(file).use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
        bitmap.recycle()
        return file
    }

    private fun decodeQrPayload(bitmap: Bitmap): String {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }
}
