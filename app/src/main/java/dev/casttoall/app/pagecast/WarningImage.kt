package dev.casttoall.app.pagecast

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import dev.casttoall.app.R
import java.io.ByteArrayOutputStream

/**
 * Builds the 1280x720 PNG warning sent from Check this network: an outlined warning box with an
 * exclamation icon and heading, then a clear warning that names the Wi-Fi network the display is
 * open to, with advice to tell the admin and secure or unplug the device.
 */
object WarningImage {
    private const val WIDTH = 1280
    private const val HEIGHT = 720
    private const val MARGIN = 150f
    private const val TEXT_WIDTH = WIDTH - 2 * MARGIN
    private const val MAX_NETWORK_CHARS = 36

    fun png(context: Context, networkName: String): ByteArray {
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

        // Outlined warning box with exclamation icon and heading.
        val boxTop = 60f
        val boxBottom = 222f
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.WHITE
        }
        canvas.drawRoundRect(RectF(MARGIN, boxTop, WIDTH - MARGIN, boxBottom), 20f, 20f, boxPaint)

        val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 46f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val headingText = context.getString(R.string.warning_image_title)
        val iconSize = 92f
        val gap = 24f
        val totalWidth = iconSize + gap + heading.measureText(headingText)
        val startX = (WIDTH - totalWidth) / 2f
        val iconTop = (boxTop + boxBottom - iconSize) / 2f
        ContextCompat.getDrawable(context, R.drawable.ic_warning)?.let { icon ->
            icon.setBounds(
                startX.toInt(),
                iconTop.toInt(),
                (startX + iconSize).toInt(),
                (iconTop + iconSize).toInt(),
            )
            icon.draw(canvas)
        }
        val metrics = heading.fontMetrics
        val baseline = (boxTop + boxBottom) / 2f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(headingText, startX + iconSize + gap, baseline, heading)

        // Wrapped warning message below the box.
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0xE6, 0xE6, 0xE6)
            textSize = 30f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val firstPaint = Paint(bodyPaint).apply { color = Color.WHITE }
        val safeName = if (networkName.length > MAX_NETWORK_CHARS) {
            networkName.take(MAX_NETWORK_CHARS - 1) + "…"
        } else {
            networkName
        }
        val paragraphs = listOf(
            context.getString(R.string.warning_image_body_1, safeName),
            context.getString(R.string.warning_image_body_2),
            context.getString(R.string.warning_image_body_3),
            context.getString(R.string.warning_image_body_4),
        )
        var y = 296f
        val lineHeight = 42f
        val paragraphGap = 14f
        for ((index, paragraph) in paragraphs.withIndex()) {
            val paint = if (index == 0) firstPaint else bodyPaint
            for (line in wrap(paragraph, paint, TEXT_WIDTH)) {
                canvas.drawText(line, MARGIN, y, paint)
                y += lineHeight
            }
            y += paragraphGap
        }

        val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0x6E, 0x6E, 0x6E)
            textSize = 17f
        }
        canvas.drawText(context.getString(R.string.app_name), MARGIN, HEIGHT - 54f, footer)

        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
        val lines = ArrayList<String>()
        for (rawParagraph in text.split('\n')) {
            var current = StringBuilder()
            for (word in rawParagraph.split(' ').filter { it.isNotEmpty() }) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    current = StringBuilder(candidate)
                } else {
                    if (current.isNotEmpty()) lines.add(current.toString())
                    var rest = word
                    while (paint.measureText(rest) > maxWidth) {
                        val count = paint.breakText(rest, true, maxWidth, null).coerceAtLeast(1)
                        lines.add(rest.substring(0, count))
                        rest = rest.substring(count)
                    }
                    current = StringBuilder(rest)
                }
            }
            if (current.isNotEmpty()) lines.add(current.toString())
        }
        return lines
    }
}
