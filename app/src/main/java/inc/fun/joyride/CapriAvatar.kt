package inc.`fun`.joyride

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.AtomicFile
import android.widget.ImageView
import java.io.File
import kotlin.math.roundToInt

/** Artwork remains in private app storage; nothing is uploaded or bundled. */
internal object CapriAvatar {
    private fun file(context: Context) = File(context.filesDir, "capri-avatar.png")

    fun save(context: Context, uri: Uri): Boolean = runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            require(w > 0 && h > 0 && w <= 16384 && h <= 16384)
            val scale = minOf(1f, 1024f / maxOf(w, h))
            decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val atomic = AtomicFile(file(context))
        try {
            val out = atomic.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                atomic.finishWrite(out)
            } catch (e: Exception) {
                atomic.failWrite(out)
                throw e
            }
        } finally {
            bitmap.recycle()
        }
        true
    }.getOrDefault(false)

    fun clear(context: Context) = AtomicFile(file(context)).delete()

    fun display(view: ImageView) {
        val saved = file(view.context)
        view.setImageResource(R.drawable.capri_neutral)
        if (saved.isFile) runCatching {
            view.setImageDrawable(ImageDecoder.decodeDrawable(ImageDecoder.createSource(saved)))
        }
    }
}
