package id.berkahtigaputeri.basicpos.ui.shared

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LuminanceRotationTest {

    private val source = byteArrayOf(1, 2, 3, 4, 5, 6)

    @Test
    fun zeroDegreesPreservesOriginalFrame() {
        val result = rotateLuminance(source, width = 2, height = 3, rotationDegrees = 0)

        assertSame(source, result.bytes)
        assertEquals(2, result.width)
        assertEquals(3, result.height)
        assertArrayEquals(source, result.bytes)
    }

    @Test
    fun ninetyDegreesRotatesClockwiseAndSwapsDimensions() {
        val result = rotateLuminance(source, width = 2, height = 3, rotationDegrees = 90)

        assertArrayEquals(byteArrayOf(5, 3, 1, 6, 4, 2), result.bytes)
        assertEquals(3, result.width)
        assertEquals(2, result.height)
    }

    @Test
    fun oneHundredEightyDegreesReversesTheFrame() {
        val result = rotateLuminance(source, width = 2, height = 3, rotationDegrees = 180)

        assertArrayEquals(byteArrayOf(6, 5, 4, 3, 2, 1), result.bytes)
        assertEquals(2, result.width)
        assertEquals(3, result.height)
    }

    @Test
    fun twoHundredSeventyDegreesRotatesCounterClockwiseAndSwapsDimensions() {
        val result = rotateLuminance(source, width = 2, height = 3, rotationDegrees = 270)

        assertArrayEquals(byteArrayOf(2, 4, 6, 1, 3, 5), result.bytes)
        assertEquals(3, result.width)
        assertEquals(2, result.height)
    }

    @Test
    fun equivalentRotationAnglesAreNormalized() {
        val result = rotateLuminance(source, width = 2, height = 3, rotationDegrees = 450)

        assertArrayEquals(byteArrayOf(5, 3, 1, 6, 4, 2), result.bytes)
        assertEquals(3, result.width)
        assertEquals(2, result.height)
    }


    @Test
    fun ninetyDegreeRotationReusesCompatibleOutputBuffer() {
        val reusableOutput = ByteArray(source.size)

        val result = rotateLuminance(
            source,
            width = 2,
            height = 3,
            rotationDegrees = 90,
            reusableOutput = reusableOutput
        )

        assertSame(reusableOutput, result.bytes)
        assertArrayEquals(byteArrayOf(5, 3, 1, 6, 4, 2), result.bytes)
    }

    @Test
    fun unsupportedRotationPreservesOriginalFrame() {
        val result = rotateLuminance(source, width = 2, height = 3, rotationDegrees = 45)

        assertSame(source, result.bytes)
        assertEquals(2, result.width)
        assertEquals(3, result.height)
        assertArrayEquals(source, result.bytes)
    }
}
