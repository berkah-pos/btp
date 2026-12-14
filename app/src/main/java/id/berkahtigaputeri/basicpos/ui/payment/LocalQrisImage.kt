package id.berkahtigaputeri.basicpos.ui.payment

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LocalQrisImage(
    imagePath: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    testTag: String = "qris.image"
) {
    val bitmapState = produceState<Bitmap?>(initialValue = null, imagePath) {
        value = withContext(Dispatchers.IO) {
            imagePath?.let { BitmapFactory.decodeFile(it) }
        }
    }
    val bitmap = bitmapState.value

    Box(
        modifier = modifier.fillMaxWidth().testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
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
        when {
            imagePath.isNullOrBlank() -> Text(
                "QRIS Statis belum diunggah.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            bitmap == null -> Text(
                "Gambar QRIS tidak dapat dibaca. Unggah ulang file resmi merchant.",
                color = MaterialTheme.colorScheme.error
            )
            else -> Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                contentScale = ContentScale.Fit
            )
        }
            }
        }
    }
}
