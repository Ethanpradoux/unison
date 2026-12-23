package fr.lulu.unison.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import fr.lulu.unison.youtube.YtParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Images des widgets : dessinées ici, car le lanceur ne sait ni charger une adresse ni flouter. */
object WidgetArt {
    private const val BACKDROP_PX = 160
    private const val BLUR_PX = 20

    /** Clarté moyenne et maximale du fond (0 à 1) : le texte blanc reste lisible sur une pochette blanche. */
    const val MEAN_LUMA = 0.26f
    const val MAX_LUMA = 0.40f

    /** Pochette carrée de [px] pixels ; null si elle ne peut pas être chargée. */
    suspend fun cover(context: Context, url: String, px: Int): Bitmap? {
        if (url.isBlank()) return null
        val request = ImageRequest.Builder(context).data(YtParser.resize(url, px)).size(px).allowHardware(false).build()
        val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image ?: return null
        return withContext(Dispatchers.Default) { square(image.toBitmap(), px) }
    }

    private fun square(source: Bitmap, px: Int): Bitmap {
        val side = minOf(source.width, source.height)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val size = minOf(side, px)
        return createBitmap(size, size).also {
            Canvas(it).drawBitmap(source, Rect(left, top, left + side, top + side), Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    /** Fond du widget : la pochette très floue, un peu plus vive et assombrie. */
    suspend fun backdrop(cover: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val n = BACKDROP_PX
        val pixels = IntArray(n * n)
        cover.scale(n, n).getPixels(pixels, 0, n, 0, 0, n, n)
        repeat(3) { blur(pixels, n, BLUR_PX) }
        darken(pixels)
        createBitmap(n, n).apply { setPixels(pixels, 0, n, 0, 0, n, n) }
    }

    /** Flou par moyenne, sur une image carrée de côté [n] ; répété trois fois, il ressemble à un flou gaussien. */
    internal fun blur(pixels: IntArray, n: Int, radius: Int) {
        val line = IntArray(n)
        fun pass(start: Int, step: Int) {
            for (i in 0 until n) line[i] = pixels[start + i * step]
            var r = 0; var g = 0; var b = 0
            fun add(i: Int, sign: Int) {
                val p = line[i.coerceIn(0, n - 1)]
                r += sign * (p shr 16 and 255); g += sign * (p shr 8 and 255); b += sign * (p and 255)
            }
            for (i in -radius..radius) add(i, 1)
            val count = 2 * radius + 1
            for (i in 0 until n) {
                pixels[start + i * step] = rgb(r / count, g / count, b / count)
                add(i + radius + 1, 1); add(i - radius, -1)
            }
        }
        for (y in 0 until n) pass(y * n, 1)
        for (x in 0 until n) pass(x, n)
    }

    internal fun darken(pixels: IntArray) {
        val mean = pixels.sumOf { luma(it).toDouble() }.toFloat() / pixels.size
        val dim = if (mean > MEAN_LUMA) MEAN_LUMA / mean else 1f
        for (i in pixels.indices) {
            val p = pixels[i]
            val l = luma(p)
            val k = if (l * dim > MAX_LUMA) MAX_LUMA / l else dim
            // Écarter chaque couleur du gris de même clarté l'avive sans l'éclaircir.
            fun channel(v: Int) = ((l * 255 + (v - l * 255) * 1.35f) * k).toInt().coerceIn(0, 255)
            pixels[i] = rgb(channel(p shr 16 and 255), channel(p shr 8 and 255), channel(p and 255))
        }
    }

    internal fun luma(p: Int) = (0.2126f * (p shr 16 and 255) + 0.7152f * (p shr 8 and 255) + 0.0722f * (p and 255)) / 255f

    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b
}
