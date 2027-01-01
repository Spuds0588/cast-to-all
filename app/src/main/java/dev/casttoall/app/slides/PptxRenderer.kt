package dev.casttoall.app.slides

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/** Draws parsed PowerPoint slides into ARGB bitmaps for the slides preview. */
class PptxRenderer(private val deck: PptxDeck) {
    private val imageCache = IdentityHashMap<ByteArray, Bitmap?>()
    private var closed = false
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    /** Renders slide [slideIndex] with its long edge at [maxDim] pixels. Returns null when closed. */
    @Synchronized
    fun render(slideIndex: Int, maxDim: Int = 1600): Bitmap? {
        if (closed) return null
        val slide = deck.slides.getOrNull(slideIndex) ?: return null
        val w = deck.widthEmu
        val h = deck.heightEmu
        if (w <= 0.0 || h <= 0.0) return null
        val bitmapW: Int
        val bitmapH: Int
        if (w >= h) {
            bitmapW = maxDim
            bitmapH = (maxDim * h / w).roundToInt().coerceAtLeast(1)
        } else {
            bitmapH = maxDim
            bitmapW = (maxDim * w / h).roundToInt().coerceAtLeast(1)
        }
        val bitmap = Bitmap.createBitmap(bitmapW, bitmapH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        slide.background?.let { canvas.drawColor(it) }
        val scale = bitmapW / w
        for (element in slide.elements) drawElement(canvas, element, scale)
        return bitmap
    }

    @Synchronized
    fun close() {
        closed = true
        for (bitmap in imageCache.values) bitmap?.recycle()
        imageCache.clear()
    }

    private fun drawElement(canvas: Canvas, element: PptxElement, scale: Double) {
        val box = element.box
        val left = (box.x * scale).toFloat()
        val top = (box.y * scale).toFloat()
        val w = (box.w * scale).toFloat()
        val h = (box.h * scale).toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.save()
        if (element.rotationDeg != 0f) {
            canvas.rotate(element.rotationDeg, left + w / 2f, top + h / 2f)
        }
        when (element) {
            is PptxElement.Shape -> drawShape(canvas, element, left, top, w, h, scale)
            is PptxElement.Picture -> drawPicture(canvas, element, left, top, w, h)
            is PptxElement.Line -> drawLine(canvas, element, left, top, w, h, scale)
            is PptxElement.Table -> drawTable(canvas, element, left, top, w, h, scale)
        }
        canvas.restore()
    }

    private fun drawShape(
        canvas: Canvas,
        shape: PptxElement.Shape,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        scale: Double,
    ) {
        val rect = RectF(left, top, left + w, top + h)
        val path = Path()
        when (shape.geometry) {
            PptxElement.ShapeGeometry.RECT -> path.addRect(rect, Path.Direction.CW)
            PptxElement.ShapeGeometry.ROUND_RECT -> {
                val radius = minOf(w, h) * 0.16667f
                path.addRoundRect(rect, radius, radius, Path.Direction.CW)
            }
            PptxElement.ShapeGeometry.ELLIPSE -> path.addOval(rect, Path.Direction.CW)
        }
        shape.fill?.let { color ->
            fillPaint.color = color
            canvas.drawPath(path, fillPaint)
        }
        shape.lineColor?.let { color ->
            linePaint.color = color
            linePaint.strokeWidth = maxOf(1f, (shape.lineWidthEmu * scale).toFloat())
            canvas.drawPath(path, linePaint)
        }
        shape.text?.let { drawText(canvas, it, left, top, w, h, scale) }
    }

    private fun drawPicture(
        canvas: Canvas,
        picture: PptxElement.Picture,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
    ) {
        val bitmap = bitmapFor(picture.data) ?: return
        if (bitmap.width <= 0 || bitmap.height <= 0) return
        val crop = picture.crop
        val safeLeft = crop.left.coerceIn(0f, 0.95f)
        val safeTop = crop.top.coerceIn(0f, 0.95f)
        val safeRight = crop.right.coerceIn(0f, 0.95f - safeLeft)
        val safeBottom = crop.bottom.coerceIn(0f, 0.95f - safeTop)
        val srcLeft = (bitmap.width * safeLeft).roundToInt()
        val srcTop = (bitmap.height * safeTop).roundToInt()
        val srcRight = (bitmap.width * (1f - safeRight)).roundToInt().coerceAtMost(bitmap.width)
        val srcBottom = (bitmap.height * (1f - safeBottom)).roundToInt().coerceAtMost(bitmap.height)
        if (srcRight <= srcLeft || srcBottom <= srcTop) return
        canvas.save()
        if (picture.flipH || picture.flipV) {
            canvas.scale(
                if (picture.flipH) -1f else 1f,
                if (picture.flipV) -1f else 1f,
                left + w / 2f,
                top + h / 2f,
            )
        }
        val src = Rect(srcLeft, srcTop, srcRight, srcBottom)
        val dst = Rect(
            left.roundToInt(),
            top.roundToInt(),
            (left + w).roundToInt(),
            (top + h).roundToInt(),
        )
        canvas.drawBitmap(bitmap, src, dst, bitmapPaint)
        canvas.restore()
    }

    private fun drawLine(
        canvas: Canvas,
        line: PptxElement.Line,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        scale: Double,
    ) {
        linePaint.color = line.color
        linePaint.strokeWidth = maxOf(1f, (line.widthEmu * scale).toFloat())
        val x1 = if (line.flipH) left + w else left
        val x2 = if (line.flipH) left else left + w
        val y1 = if (line.flipV) top + h else top
        val y2 = if (line.flipV) top else top + h
        canvas.drawLine(x1, y1, x2, y2, linePaint)
    }

    private fun drawTable(
        canvas: Canvas,
        table: PptxElement.Table,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        scale: Double,
    ) {
        val totalCols = table.columnsEmu.sum().takeIf { it > 0.0 } ?: w.toDouble()
        val totalRows = table.rows.sumOf { it.heightEmu }.takeIf { it > 0.0 } ?: h.toDouble()
        val colScale = w / totalCols
        val rowScale = h / totalRows
        val colEdges = DoubleArray(table.columnsEmu.size + 1)
        for (i in table.columnsEmu.indices) colEdges[i + 1] = colEdges[i] + table.columnsEmu[i] * colScale
        val rowEdges = DoubleArray(table.rows.size + 1)
        for (i in table.rows.indices) rowEdges[i + 1] = rowEdges[i] + table.rows[i].heightEmu * rowScale
        val border = maxOf(1f, (0.75 * 12700.0 * scale).toFloat())
        for (ri in table.rows.indices) {
            val row = table.rows[ri]
            var col = 0
            for (cell in row.cells) {
                if (col >= table.columnsEmu.size) break
                val colSpan = cell.colSpan.coerceAtMost(table.columnsEmu.size - col)
                val rowSpan = cell.rowSpan.coerceAtMost(table.rows.size - ri)
                val x1 = left + colEdges[col].toFloat()
                val x2 = left + colEdges[col + colSpan].toFloat()
                val y1 = top + rowEdges[ri].toFloat()
                val y2 = top + rowEdges[ri + rowSpan].toFloat()
                if (!cell.merged) {
                    cell.fill?.let { color ->
                        fillPaint.color = color
                        canvas.drawRect(x1, y1, x2, y2, fillPaint)
                    }
                    linePaint.color = 0xFFB0B0B0.toInt()
                    linePaint.strokeWidth = border
                    canvas.drawRect(x1, y1, x2, y2, linePaint)
                    cell.text?.let { drawText(canvas, it, x1, y1, x2 - x1, y2 - y1, scale) }
                }
                col += cell.colSpan.coerceAtLeast(1)
            }
        }
    }

    private fun drawText(
        canvas: Canvas,
        text: PptxText,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        scale: Double,
    ) {
        val contentLeft = left + (text.insetLeft * scale).toFloat()
        val contentTop = top + (text.insetTop * scale).toFloat()
        val contentRight = left + w - (text.insetRight * scale).toFloat()
        val contentBottom = top + h - (text.insetBottom * scale).toFloat()
        val availableW = (contentRight - contentLeft).toInt()
        val availableH = contentBottom - contentTop
        if (availableW <= 0 || availableH <= 0f) return

        val builder = SpannableStringBuilder()
        val paragraphs = text.paragraphs
        for ((index, paragraph) in paragraphs.withIndex()) {
            val paraStart = builder.length
            val baseRun = paragraph.runs.firstOrNull()
            val bullet = paragraph.bullet
            if (bullet != null) {
                appendRun(
                    builder,
                    PptxRun(
                        text = bullet,
                        sizePt = baseRun?.sizePt ?: 18.0,
                        bold = baseRun?.bold ?: false,
                        italic = baseRun?.italic ?: false,
                        underline = false,
                        color = baseRun?.color ?: 0xFF000000.toInt(),
                    ),
                    scale,
                )
            }
            for (run in paragraph.runs) appendRun(builder, run, scale)
            val isLast = index == paragraphs.lastIndex
            if (!isLast) builder.append('\n')
            val paraEnd = builder.length
            if (paraEnd <= paraStart) continue
            val alignment = when (paragraph.align) {
                PptxAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
                PptxAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                PptxAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            }
            builder.setSpan(
                AlignmentSpan.Standard(alignment),
                paraStart,
                paraEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            val levelIndent = (paragraph.level.coerceAtLeast(0) * 0.25 * 914400.0 * scale).toInt()
            val bulletHang = if (bullet != null) (0.22 * 914400.0 * scale).toInt() else 0
            if (levelIndent > 0 || bulletHang > 0) {
                builder.setSpan(
                    LeadingMarginSpan.Standard(levelIndent, levelIndent + bulletHang),
                    paraStart,
                    paraEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        if (builder.isEmpty()) return

        val basePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.SANS_SERIF
            textSize = (18.0 * 12700.0 * scale).toFloat()
            color = Color.BLACK
        }
        val layout = StaticLayout.Builder.obtain(builder, 0, builder.length, basePaint, availableW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.0f)
            .build()
        var yOffset = when (text.anchor) {
            PptxAnchor.TOP -> 0f
            PptxAnchor.MIDDLE -> (availableH - layout.height) / 2f
            PptxAnchor.BOTTOM -> availableH - layout.height
        }
        if (yOffset < 0f) yOffset = 0f
        canvas.save()
        canvas.clipRect(contentLeft, contentTop, contentRight, contentBottom)
        canvas.translate(contentLeft, contentTop + yOffset)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun appendRun(builder: SpannableStringBuilder, run: PptxRun, scale: Double) {
        if (run.text.isEmpty()) return
        val start = builder.length
        builder.append(run.text)
        val end = builder.length
        val sizePx = (run.sizePt * 12700.0 * scale).roundToInt().coerceAtLeast(1)
        builder.setSpan(AbsoluteSizeSpan(sizePx, false), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(
            ForegroundColorSpan(run.color),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        if (run.bold || run.italic) {
            val style = when {
                run.bold && run.italic -> Typeface.BOLD_ITALIC
                run.bold -> Typeface.BOLD
                else -> Typeface.ITALIC
            }
            builder.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (run.underline) {
            builder.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun bitmapFor(data: ByteArray): Bitmap? {
        if (imageCache.containsKey(data)) return imageCache[data]
        val decoded = runCatching { BitmapFactory.decodeByteArray(data, 0, data.size) }.getOrNull()
        imageCache[data] = decoded
        return decoded
    }
}
