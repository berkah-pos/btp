package id.berkahtigaputeri.basicpos.ui.payment

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToPx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.min

private const val QRIS_IMAGE_QUALITY_OVERSAMPLE = 2

private sealed interface LocalQrisImageState {
    data object Loading : LocalQrisImageState
    data object Missing : LocalQrisImageState
    data object Invalid : LocalQrisImageState
    data class Ready(val bitmap: Bitmap) : LocalQrisImageState
}

@Composable
fun LocalQrisImage(
    imagePath: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    testTag: String = "qris.image"
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val horizontalPaddingPx = with(density) { 24.dp.roundToPx() }
        val targetWidthPx = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - horizontalPaddingPx).coerceAtLeast(1)
        } else {
            with(density) { 360.dp.roundToPx() }
        }
        val targetHeightPx = with(density) { 300.dp.roundToPx() }
        // Decode at 2x the rendered pixel size to retain edge definition for merchant QR modules.
        val decodeWidthPx = (targetWidthPx.toLong() * QRIS_IMAGE_QUALITY_OVERSAMPLE)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val decodeHeightPx = (targetHeightPx.toLong() * QRIS_IMAGE_QUALITY_OVERSAMPLE)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        val imageState by produceState<LocalQrisImageState>(
            initialValue = if (imagePath.isNullOrBlank()) {
                LocalQrisImageState.Missing
            } else {
                LocalQrisImageState.Loading
            },
            imagePath,
            decodeWidthPx,
            decodeHeightPx
        ) {
            if (imagePath.isNullOrBlank()) {
                value = LocalQrisImageState.Missing
            } else {
                val decoded = try {
                    withContext(Dispatchers.IO) {
                        decodeStaticQrisBitmap(
                            imagePath = imagePath,
                            targetWidthPx = decodeWidthPx,
                            targetHeightPx = decodeHeightPx
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                value = if (decoded == null) {
                    LocalQrisImageState.Invalid
                } else {
                    LocalQrisImageState.Ready(decoded)
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp).padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                when (val state = imageState) {
                    LocalQrisImageState.Loading -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator()
                        Text("Memuat gambar QRIS…", style = MaterialTheme.typography.bodySmall)
                    }
                    LocalQrisImageState.Missing -> Text(
                        "QRIS Statis belum diunggah.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LocalQrisImageState.Invalid -> Text(
                        "Gambar QRIS tidak dapat dibaca. Pilih ulang file gambar merchant yang valid.",
                        color = MaterialTheme.colorScheme.error
                    )
                    is LocalQrisImageState.Ready -> Image(
                        bitmap = state.bitmap.asImageBitmap(),
                        contentDescription = contentDescription,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                        contentScale = ContentScale.Fit
                    )
                }
            }
        }
    }
}

/**
 * Reads image bounds first, then samples the original file to the size required by the
 * display. The selected source file is never modified or replaced by the decoded bitmap.
 */
internal fun decodeStaticQrisBitmap(
    imagePath: String,
    targetWidthPx: Int,
    targetHeightPx: Int
): Bitmap? {
    if (targetWidthPx <= 0 || targetHeightPx <= 0 || imagePath.isBlank()) return null

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(imagePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val options = BitmapFactory.Options().apply {
        inSampleSize = calculateQrisImageSampleSize(
            sourceWidth = bounds.outWidth,
            sourceHeight = bounds.outHeight,
            targetWidth = targetWidthPx,
            targetHeight = targetHeightPx
        )
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(imagePath, options)
}

/**
 * Chooses the largest power-of-two sample that does not undershoot the image's fitted
 * display dimensions. The full source aspect ratio and quiet zone remain intact.
 */
internal fun calculateQrisImageSampleSize(
    sourceWidth: Int,
    sourceHeight: Int,
    targetWidth: Int,
    targetHeight: Int
): Int {
    if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
        return 1
    }

    val fitScale = min(
        targetWidth.toDouble() / sourceWidth.toDouble(),
        targetHeight.toDouble() / sourceHeight.toDouble()
    )
    val requiredWidth = ceil(sourceWidth * fitScale).toInt().coerceAtLeast(1)
    val requiredHeight = ceil(sourceHeight * fitScale).toInt().coerceAtLeast(1)

    var sampleSize = 1
    while (sampleSize <= Int.MAX_VALUE / 2) {
        val candidate = sampleSize * 2
        if (sourceWidth / candidate < requiredWidth ||
            sourceHeight / candidate < requiredHeight
        ) {
            break
        }
        sampleSize = candidate
    }
    return sampleSize
}
