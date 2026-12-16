package id.berkahtigaputeri.basicpos.ui.shared

/**
 * Luminance frame after applying the camera frame's clockwise rotation.
 */
internal data class RotatedLuminance(
    val bytes: ByteArray,
    val width: Int,
    val height: Int
)

/**
 * Rotates a row-major luminance byte array by 0, 90, 180, or 270 degrees clockwise.
 *
 * Unknown rotation values preserve the original frame, matching the previous scanner
 * implementations. The zero-degree case also reuses the original byte array.
 */
internal fun rotateLuminance(
    data: ByteArray,
    width: Int,
    height: Int,
    rotationDegrees: Int,
    reusableOutput: ByteArray? = null
): RotatedLuminance =
    when (rotationDegrees.mod(360)) {
        0 -> RotatedLuminance(data, width, height)
        90 -> {
            val rotated = reusableOutput?.takeIf { it.size == data.size } ?: ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[x * height + (height - 1 - y)] = data[y * width + x]
                }
            }
            RotatedLuminance(rotated, height, width)
        }
        180 -> {
            val rotated = reusableOutput?.takeIf { it.size == data.size } ?: ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[(height - 1 - y) * width + (width - 1 - x)] =
                        data[y * width + x]
                }
            }
            RotatedLuminance(rotated, width, height)
        }
        270 -> {
            val rotated = reusableOutput?.takeIf { it.size == data.size } ?: ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[(width - 1 - x) * height + y] = data[y * width + x]
                }
            }
            RotatedLuminance(rotated, height, width)
        }
        else -> RotatedLuminance(data, width, height)
    }
