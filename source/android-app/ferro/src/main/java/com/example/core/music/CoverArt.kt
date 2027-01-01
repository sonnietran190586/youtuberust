package com.example.core.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.R
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [disc] fills the middle of the record; [isReal] is false for a drawn cover. */
data class Cover(val image: Bitmap, val disc: Bitmap, val isReal: Boolean)

/**
 * Finds a song's cover: the owner's choice, then the picture inside the file, then the source
 * video's thumbnail, then one found online, then a drawn one.
 */
class CoverArt(private val context: Context) {
    private val cache = object : LruCache<String, Cover>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Cover) =
            value.image.byteCount + if (value.disc === value.image) 0 else value.disc.byteCount
    }
    private val letterFont: Typeface? by lazy { runCatching { ResourcesCompat.getFont(context, R.font.bangers) }.getOrNull() }

    private fun cacheKey(song: Song, choice: CoverChoice?, small: Boolean) = "${song.key}|${choice?.source}|${choice?.path}|$small"

    fun cached(song: Song, choice: CoverChoice?, small: Boolean): Cover? = cache.get(cacheKey(song, choice, small))

    suspend fun load(song: Song, choice: CoverChoice?, small: Boolean): Cover = withContext(Dispatchers.IO) {
        cached(song, choice, small) ?: run {
            val size = if (small) SMALL else LARGE
            val real = findReal(song, choice, size)
            val cover = if (real != null) Cover(real, real, true) else drawn(song, size, small)
            cover.also { cache.put(cacheKey(song, choice, small), it) }
        }
    }

    suspend fun hasOwnCover(song: Song): Boolean = withContext(Dispatchers.IO) { embedded(song, SMALL) != null || song.thumbnailUrl.isNotBlank() }

    private suspend fun findReal(song: Song, choice: CoverChoice?, size: Int): Bitmap? = when (choice?.source) {
        CoverSource.NONE -> null
        CoverSource.PICKED -> decodeFile(choice.path, size)
        else -> embedded(song, size) ?: remote(song.thumbnailUrl, size) ?: choice?.path?.let { decodeFile(it, size) }
    }

    private fun embedded(song: Song, size: Int): Bitmap? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            if (song.key.startsWith("content://")) retriever.setDataSource(context, Uri.parse(song.key))
            else retriever.setDataSource(song.key)
            retriever.embeddedPicture
        } finally {
            retriever.release()
        }
    }.getOrNull()?.let { bytes -> decode(size) { opts -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) } }

    private suspend fun remote(url: String, size: Int): Bitmap? {
        if (!url.startsWith("http")) return null
        val request = ImageRequest.Builder(context).data(url).allowHardware(false).size(size * 2).build()
        val result = runCatching { Coil.imageLoader(context).execute(request) }.getOrNull() as? SuccessResult
        return (result?.drawable as? BitmapDrawable)?.bitmap?.let { square(it, size) }
    }

    private fun decodeFile(path: String, size: Int): Bitmap? =
        decode(size) { opts -> BitmapFactory.decodeFile(path, opts) }

    private fun decode(size: Int, read: (BitmapFactory.Options) -> Bitmap?): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(opts)
        if (opts.outWidth <= 0) return null
        opts.inSampleSize = max(1, Integer.highestOneBit(max(1, min(opts.outWidth, opts.outHeight) / size)))
        opts.inJustDecodeBounds = false
        read(opts)?.let { square(it, size) }
    }.getOrNull()

    /** YouTube pictures often carry black bands above and below; they are left out. */
    private fun bandHeight(src: Bitmap): Int {
        fun isBlack(y: Int) = (0 until 16).all { i ->
            val c = src.getPixel(i * (src.width - 1) / 15, y)
            Color.red(c) < 18 && Color.green(c) < 18 && Color.blue(c) < 18
        }
        var band = 0
        while (band < src.height / 5 && isBlack(band) && isBlack(src.height - 1 - band)) band++
        return band
    }

    private fun square(source: Bitmap, size: Int): Bitmap {
        val band = bandHeight(source)
        val src = if (band == 0) source else Bitmap.createBitmap(source, 0, band, source.width, source.height - 2 * band)
        val side = min(src.width, src.height)
        val out = min(side, size)
        val result = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888)
        val left = (src.width - side) / 2
        val top = (src.height - side) / 2
        Canvas(result).drawBitmap(src, Rect(left, top, left + side, top + side), Rect(0, 0, out, out), Paint(Paint.FILTER_BITMAP_FLAG))
        return result
    }

    /** The owner's retro picture with the song's first letter on it. */
    private fun drawn(song: Song, size: Int, small: Boolean): Cover {
        val letter = CoverLetter.of(song.title)
        val background = Bitmap.createScaledBitmap(BitmapFactory.decodeResource(context.resources, R.drawable.default_cover), size, size, true)
        val image = background.copy(Bitmap.Config.ARGB_8888, true)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = letterFont
            if (letterFont == null || !hasGlyph(letter)) typeface = Typeface.DEFAULT_BOLD
            textSize = 100f
            strokeJoin = Paint.Join.ROUND
        }
        val bounds = Rect()
        paint.getTextBounds(letter, 0, letter.length, bounds)
        // Sized and centred by the ink itself, so every letter sits exactly in the middle
        val scale = min((if (small) 0.58f else 0.46f) * size / bounds.height(), (if (small) 0.66f else 0.54f) * size / bounds.width())
        paint.textSize = 100f * scale
        paint.getTextBounds(letter, 0, letter.length, bounds)
        // A shape, not text: Android's high-contrast text option would put a black outline around it
        val shape = Path()
        paint.getTextPath(letter, 0, letter.length, size / 2f - bounds.exactCenterX(), size / 2f - bounds.exactCenterY(), shape)
        val canvas = Canvas(image)
        val outline = size * 0.036f
        fun draw(color: Int, border: Float, offset: Float) {
            paint.color = color
            paint.style = if (border > 0f) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
            paint.strokeWidth = border
            canvas.save()
            canvas.translate(offset, offset)
            canvas.drawPath(shape, paint)
            canvas.restore()
        }
        // A raised sign: a teal side as deep as the stripes' colour, a dark edge, a cream face
        val depth = size * 0.03f
        val steps = max(1, depth.toInt())
        draw(INK, outline * 1.3f, depth)
        for (step in steps downTo 1) draw(TEAL, outline, depth * step / steps)
        draw(INK, outline, 0f)
        draw(CREAM, 0f, 0f)
        return Cover(image, background, false)
    }

    companion object {
        const val SMALL = 176
        const val LARGE = 800
        private const val CREAM = 0xFFFFF4D6.toInt()
        private const val INK = 0xFF1B1040.toInt()
        private const val TEAL = 0xFF1C96AA.toInt()
        fun folder(context: Context) = File(context.filesDir, "covers").apply { mkdirs() }
    }
}
