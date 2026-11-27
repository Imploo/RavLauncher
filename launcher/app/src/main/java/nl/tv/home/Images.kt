package nl.tv.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Small poster loader: downsampled RGB_565 bitmaps, memory LRU, 4 worker threads. */
object Images {
    private val cache = object : LruCache<String, Bitmap>(40 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    fun load(ctx: Context, url: String?, view: ImageView, targetWidthPx: Int) {
        view.tag = url
        if (url.isNullOrEmpty()) { view.setImageDrawable(null); return }
        cache.get(url)?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        val app = ctx.applicationContext
        pool.execute {
            val bmp = try { decode(app, url, targetWidthPx) } catch (t: Throwable) { null }
            if (bmp != null) cache.put(url, bmp)
            main.post { if (view.tag == url && bmp != null) view.setImageBitmap(bmp) }
        }
    }

    private fun decode(ctx: Context, url: String, targetW: Int): Bitmap? {
        val bytes = if (url.startsWith("http://") || url.startsWith("https://")) {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.instanceFollowRedirects = true
            try { conn.inputStream.use { it.readBytes() } } finally { conn.disconnect() }
        } else {
            ctx.contentResolver.openInputStream(Uri.parse(url))?.use { it.readBytes() } ?: return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetW) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
