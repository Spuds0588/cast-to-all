package dev.casttoall.app.pagecast

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import dev.casttoall.app.R
import java.io.ByteArrayOutputStream

/** Builds the 1280x720 PNG sent from Check this network to confirm a display works. */
object TestImage {
    private const val WIDTH = 1280
    private const val HEIGHT = 720
    private const val LOGO_SIZE = 220

    fun png(context: Context): ByteArray {
        val bitmap = createBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)

        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.WHITE
            alpha = 70
        }
        canvas.drawRect(36f, 36f, WIDTH - 36f, HEIGHT - 36f, frame)

        val logoLeft = (WIDTH - LOGO_SIZE) / 2
        val logoTop = 130
        ContextCompat.getDrawable(context, R.drawable.ic_logo)?.let { logo ->
            logo.setBounds(logoLeft, logoTop, logoLeft + LOGO_SIZE, logoTop + LOGO_SIZE)
            logo.draw(canvas)
        }

        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 56f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        canvas.drawText(context.getString(R.string.app_name), WIDTH / 2f, 455f, title)

        val subtitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0xA6, 0xA6, 0xA6)
            textSize = 28f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(context.getString(R.string.network_test_title), WIDTH / 2f, 502f, subtitle)

        val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0x6E, 0x6E, 0x6E)
            textSize = 22f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(context.getString(R.string.test_image_hint), WIDTH / 2f, 590f, hint)

        val out = ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}
