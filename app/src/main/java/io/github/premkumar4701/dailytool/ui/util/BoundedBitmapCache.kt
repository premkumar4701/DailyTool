package io.github.premkumar4701.dailytool.ui.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Memory-bounded LRU cache for downsampled result-card preview bitmaps.
 * Decodes strictly off the main thread and holds no Activity or Context references.
 */
object BoundedBitmapCache {
    private const val MAX_CACHE_KB = 16 * 1024 // 16 MiB cap

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    suspend fun loadDownsampled(
        path: String?,
        targetMaxPx: Int = 1080,
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext null
        val key = "$path@$targetMaxPx"
        val cached = cache.get(key)
        if (cached != null && !cached.isRecycled) {
            return@withContext cached
        }
        val decoded = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= targetMaxPx ||
                bounds.outHeight / (sampleSize * 2) >= targetMaxPx
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(path, opts)
        }.getOrNull() ?: return@withContext null

        cache.put(key, decoded)
        decoded
    }

    fun clear() {
        cache.evictAll()
    }
}
