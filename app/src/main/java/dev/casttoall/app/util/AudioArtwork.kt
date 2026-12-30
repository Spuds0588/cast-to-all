package dev.casttoall.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.appcompat.content.res.AppCompatResources
import dev.casttoall.app.R
import java.io.ByteArrayOutputStream

/**
 * "Now playing" artwork for audio casts: a black square with the app's white headphones icon,
 * rendered on the device. The local proxy serves the PNG at /<token>/art for Cast and DLNA
 * receivers; AirPlay gets the same bytes through media3 metadata. No bundled image assets.
 */
object AudioArtwork {
    private const val SIZE = 640
    private const val ICON_SIZE = 380

    @Volatile
    private var cached: ByteArray? = null

    fun png(context: Context): ByteArray {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val bytes = render(context.applicationContext)
            cached = bytes
            return bytes
        }
    }

    private fun render(context: Context): ByteArray {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val icon = AppCompatResources.getDrawable(context, R.drawable.ic_audio)
        if (icon != null) {
            val left = (SIZE - ICON_SIZE) / 2
            val top = (SIZE - ICON_SIZE) / 2
            icon.setBounds(left, top, left + ICON_SIZE, top + ICON_SIZE)
            icon.draw(canvas)
        }
        val out = ByteArrayOutputStream(16 * 1024)
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}
