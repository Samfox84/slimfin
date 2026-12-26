package io.github.samfox84.slimfin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.http.HttpResponseCache
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Small posters: fetched three at a time, kept in memory and on disk (HTTP cache). */
object Images {
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun init(context: Context) {
        if (HttpResponseCache.getInstalled() == null)
            runCatching { HttpResponseCache.install(File(context.cacheDir, "http"), 60L * 1024 * 1024) }
    }

    fun load(view: ImageView, url: String?) {
        view.tag = url
        if (url == null) { view.setImageDrawable(null); return }
        cache.get(url)?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        pool.execute {
            val bitmap = try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 15_000
                c.useCaches = true
                c.inputStream.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.RGB_565
                    })
                }
            } catch (_: Exception) { null }
            if (bitmap != null) {
                cache.put(url, bitmap)
                main.post { if (view.tag == url) view.setImageBitmap(bitmap) }
            }
        }
    }
}
