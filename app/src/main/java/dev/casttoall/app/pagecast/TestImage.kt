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
    private const val LOGO_SIZE = 190
    private const val MAX_NAME_WIDTH = WIDTH - 180f
    private const val MAX_NAME_CHARS = 80

    /** Cleans a display name for drawing and falls back when it is blank. */
    internal fun cleanDeviceName(raw: String, fallback: String): String {
        val cleaned = raw.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim()
        val name = cleaned.ifEmpty { fallback }
        return if (name.length > MAX_NAME_CHARS) {
            name.take(MAX_NAME_CHARS - 1) + "…"
        } else {
            name
        }
    }

    fun png(context: Context, deviceName: String): ByteArray {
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
        val logoTop = 72
        ContextCompat.getDrawable(context, R.drawable.ic_logo)?.let { logo ->
            logo.setBounds(logoLeft, logoTop, logoLeft + LOGO_SIZE, logoTop + LOGO_SIZE)
            logo.draw(canvas)
        }

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0xA6, 0xA6, 0xA6)
            textSize = 22f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(context.getString(R.string.test_image_device_label), WIDTH / 2f, 316f, label)

        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val name = cleanDeviceName(
            deviceName,
            context.getString(R.string.test_image_unknown_display),
        )
        var nameSize = 54f
        namePaint.textSize = nameSize
        while (nameSize > 26f && namePaint.measureText(name) > MAX_NAME_WIDTH) {
            nameSize -= 2f
            namePaint.textSize = nameSize
        }
        canvas.drawText(ellipsize(name, namePaint), WIDTH / 2f, 386f, namePaint)

        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 56f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        canvas.drawText(context.getString(R.string.app_name), WIDTH / 2f, 478f, title)

        val subtitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0xA6, 0xA6, 0xA6)
            textSize = 28f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(context.getString(R.string.network_test_title), WIDTH / 2f, 522f, subtitle)

        val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0x6E, 0x6E, 0x6E)
            textSize = 22f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(context.getString(R.string.test_image_hint), WIDTH / 2f, 596f, hint)

        val out = ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun ellipsize(text: String, paint: Paint): String {
        if (paint.measureText(text) <= MAX_NAME_WIDTH) return text
        var end = text.length
        while (end > 1) {
            val candidate = text.substring(0, end).trimEnd().trimEnd('…') + "…"
            if (paint.measureText(candidate) <= MAX_NAME_WIDTH) return candidate
            end--
        }
        return "…"
    }
}
