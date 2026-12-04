package net.homelab.library.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object CoverCache {
    val memory = LruCache<String, ImageBitmap>(80)

    /** Decodes an image file scaled down to roughly [targetWidth] pixels wide. */
    fun decode(file: File, targetWidth: Int = 400): ImageBitmap? {
        if (!file.exists() || file.length() == 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap()
    }
}

/**
 * A book cover. [load] is called off the main thread only if [key] isn't cached;
 * while it loads (or if it fails) a plain card with the title is shown instead.
 */
@Composable
fun Cover(key: String, title: String, modifier: Modifier = Modifier, load: suspend () -> ImageBitmap?) {
    val image by produceState<ImageBitmap?>(initialValue = CoverCache.memory.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) { runCatching { load() }.getOrNull() }
                ?.also { CoverCache.memory.put(key, it) }
        }
    }
    Box(
        modifier
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFD9CFB8)),
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) {
            Image(img, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(
                title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF3B2F1E),
                textAlign = TextAlign.Center, maxLines = 5, modifier = Modifier.padding(10.dp),
            )
        }
    }
}
