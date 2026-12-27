package com.yty.localagent.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yty.localagent.R
import java.io.File
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface ChatImageLoad {
    data object Loading : ChatImageLoad
    data object Missing : ChatImageLoad
    data class Ready(val bitmap: ImageBitmap) : ChatImageLoad
}

/** 自写 LRU，不为聊天图片引入图片加载库。只在 IO 线程读写。 */
private object ChatImageCache {
    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun load(path: String, maxSize: Int): ImageBitmap? {
        val file = File(path)
        if (!file.isFile) return null
        val key = "$path:${file.lastModified()}:${file.length()}:$maxSize"
        cache.get(key)?.let { return it.asImageBitmap() }
        val bitmap = decode(file, maxSize) ?: return null
        cache.put(key, bitmap)
        return bitmap.asImageBitmap()
    }

    private fun decode(file: File, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxSize * 2) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        val longest = max(decoded.width, decoded.height)
        if (longest <= maxSize) return decoded
        val scale = maxSize.toFloat() / longest
        val width = (decoded.width * scale).toInt().coerceAtLeast(1)
        val height = (decoded.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(decoded, width, height, true).also { scaled ->
            if (scaled !== decoded) decoded.recycle()
        }
    }

    private const val MAX_CACHE_KB = 16 * 1024
}

@Composable
fun ChatAsyncImage(
    path: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    maxSize: Int = 512,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val state by produceState<ChatImageLoad>(
        initialValue = ChatImageLoad.Loading,
        key1 = path,
        key2 = maxSize,
    ) {
        value = withContext(Dispatchers.IO) {
            ChatImageCache.load(path, maxSize)
                ?.let { ChatImageLoad.Ready(it) }
                ?: ChatImageLoad.Missing
        }
    }
    when (val current = state) {
        ChatImageLoad.Loading -> Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        ChatImageLoad.Missing -> Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.chat_image_missing),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ChatImageLoad.Ready -> Image(
            bitmap = current.bitmap,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
    }
}
