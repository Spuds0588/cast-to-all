package dev.casttoall.app.slides

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

/** Thrown when a PowerPoint file cannot be read as a slide deck. */
class PptxException(message: String) : Exception(message)

/** A parsed PowerPoint (.pptx) deck. Positions and sizes are in English Metric Units (EMU). */
data class PptxDeck(
    val widthEmu: Double,
    val heightEmu: Double,
    val slides: List<PptxSlide>,
)

data class PptxSlide(
    val background: Int?,
    val elements: List<PptxElement>,
)

data class PptxBox(val x: Double, val y: Double, val w: Double, val h: Double)

sealed class PptxElement {
    abstract val box: PptxBox
    abstract val rotationDeg: Float

    enum class ShapeGeometry { RECT, ROUND_RECT, ELLIPSE }

    data class Shape(
        override val box: PptxBox,
        override val rotationDeg: Float = 0f,
        val fill: Int? = null,
        val lineColor: Int? = null,
        val lineWidthEmu: Double = 0.0,
        val geometry: ShapeGeometry = ShapeGeometry.RECT,
        val text: PptxText? = null,
    ) : PptxElement()

    class Picture(
        override val box: PptxBox,
        override val rotationDeg: Float,
        val data: ByteArray,
        val crop: PptxCrop = PptxCrop(),
        val flipH: Boolean = false,
        val flipV: Boolean = false,
    ) : PptxElement()

    data class Line(
        override val box: PptxBox,
        override val rotationDeg: Float = 0f,
        val color: Int = 0xFF000000.toInt(),
        val widthEmu: Double = 12700.0,
        val flipH: Boolean = false,
        val flipV: Boolean = false,
    ) : PptxElement()

    data class Table(
        override val box: PptxBox,
        override val rotationDeg: Float = 0f,
        val columnsEmu: List<Double>,
        val rows: List<PptxTableRow>,
    ) : PptxElement()
}

data class PptxCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

data class PptxTableRow(val heightEmu: Double, val cells: List<PptxTableCell>)

data class PptxTableCell(
    val fill: Int?,
    val text: PptxText?,
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val merged: Boolean = false,
)

enum class PptxAlign { LEFT, CENTER, RIGHT }

enum class PptxAnchor { TOP, MIDDLE, BOTTOM }

data class PptxText(
    val paragraphs: List<PptxParagraph>,
    val anchor: PptxAnchor = PptxAnchor.TOP,
    val insetLeft: Double = 91440.0,
    val insetTop: Double = 45720.0,
    val insetRight: Double = 91440.0,
    val insetBottom: Double = 45720.0,
)

data class PptxParagraph(
    val align: PptxAlign,
    val level: Int,
    val bullet: String?,
    val runs: List<PptxRun>,
)

data class PptxRun(
    val text: String,
    val sizePt: Double,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val color: Int,
)

/**
 * Reads a PowerPoint Open XML deck (.pptx, .ppsx, .pptm) from ZIP bytes.
 *
 * This is a basic static renderer: it reads slide order, backgrounds, placeholder geometry,
 * text runs and bullets, simple shapes, pictures, tables, lines, and group transforms. It
 * ignores animations, charts, SmartArt, embedded audio/video, notes, and theme font faces.
 * Text is rendered on the phone in [PptxRenderer].
 */
class PptxParser private constructor(private val entries: Map<String, ByteArray>) {

    private data class Relationship(val target: String, val type: String)

    private class PartContext(val rels: Map<String, Relationship>)

    private class PlaceholderDef(
        val type: String,
        val idx: Int?,
        val box: PptxBox,
        val textStyles: LevelStyles? = null,
    )

    private class PartShapes(
        val background: Int?,
        val placeholders: List<PlaceholderDef>,
        val elements: List<PptxElement>,
    )

    private sealed class BulletDef {
        object None : BulletDef()
        data class Char(val ch: String) : BulletDef()
        object Number : BulletDef()
    }

    private data class LevelStyle(
        val sizePt: Double? = null,
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val color: Int? = null,
        val align: PptxAlign? = null,
        val bullet: BulletDef? = null,
    )

    private class LevelStyles(val levels: List<LevelStyle?>) {
        fun level(index: Int): LevelStyle? = levels.getOrNull(index)

        fun mergedWith(overrideStyles: LevelStyles?): LevelStyles {
            if (overrideStyles == null) return this
            val merged = ArrayList<LevelStyle?>(9)
            for (index in 0 until 9) {
                val base = levels.getOrNull(index)
                val over = overrideStyles.levels.getOrNull(index)
                merged.add(
                    when {
                        base == null -> over
                        over == null -> base
                        else -> LevelStyle(
                            sizePt = over.sizePt ?: base.sizePt,
                            bold = over.bold ?: base.bold,
                            italic = over.italic ?: base.italic,
                            color = over.color ?: base.color,
                            align = over.align ?: base.align,
                            bullet = over.bullet ?: base.bullet,
                        )
                    },
                )
            }
            return LevelStyles(merged)
        }
    }

    private class MasterStyles(
        val title: LevelStyles,
        val body: LevelStyles,
        val other: LevelStyles,
    ) {
        fun forKind(kind: StyleKind): LevelStyles = when (kind) {
            StyleKind.TITLE -> title
            StyleKind.BODY -> body
            StyleKind.OTHER -> other
        }
    }

    private enum class StyleKind { TITLE, BODY, OTHER }

    private data class Transform(val sx: Double, val sy: Double, val tx: Double, val ty: Double) {
        fun apply(box: PptxBox): PptxBox =
            PptxBox(sx * box.x + tx, sy * box.y + ty, box.w * sx, box.h * sy)

        fun scale(): Double = minOf(sx, sy)

        companion object {
            val IDENTITY = Transform(1.0, 1.0, 0.0, 0.0)
        }
    }

    private data class XfrmData(
        val box: PptxBox,
        val rotationDeg: Float,
        val flipH: Boolean,
        val flipV: Boolean,
    )

    private val documents = HashMap<String, Document>()
    private val relsCache = HashMap<String, Map<String, Relationship>>()
    private val layoutCache = HashMap<String, PartShapes>()
    private var themeColors: Map<String, Int> = defaultThemeColors()
    private var presentationW = DEFAULT_SLIDE_W
    private var presentationH = DEFAULT_SLIDE_H
    private var masterStyles = MasterStyles(emptyLevels(), emptyLevels(), emptyLevels())
    private var masterData: PartShapes? = null

    companion object {
        const val MAX_DECK_BYTES = 96L * 1024 * 1024
        private const val P_NS = "http://schemas.openxmlformats.org/presentationml/2006/main"
        private const val A_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"
        private const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        private const val DEFAULT_SLIDE_W = 12192000.0
        private const val DEFAULT_SLIDE_H = 6858000.0
        private const val DEFAULT_TEXT_PT = 18.0
        private val COLOR_ELEMENTS = setOf("srgbClr", "schemeClr", "sysClr", "prstClr")

        fun parse(bytes: ByteArray): PptxDeck {
            if (bytes.isEmpty()) throw PptxException("empty file")
            val entries = readZip(bytes)
            if (!entries.containsKey("ppt/presentation.xml")) {
                throw PptxException("not a PowerPoint file")
            }
            return PptxParser(entries).parseDeck()
        }

        private fun readZip(bytes: ByteArray): Map<String, ByteArray> {
            val entries = HashMap<String, ByteArray>()
            var total = 0L
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.removePrefix("/")
                    val out = ByteArrayOutputStream()
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_DECK_BYTES) throw PptxException("PowerPoint file is too large")
                        out.write(buffer, 0, read)
                    }
                    entries[name] = out.toByteArray()
                }
            }
            return entries
        }

        private fun emptyLevels(): LevelStyles =
            LevelStyles(List(9) { null })

        private fun defaultThemeColors(): Map<String, Int> = mapOf(
            "dk1" to 0x000000,
            "lt1" to 0xFFFFFF,
            "dk2" to 0x1F497D,
            "lt2" to 0xEEECE1,
            "accent1" to 0x4F81BD,
            "accent2" to 0xC0504D,
            "accent3" to 0x9BBB59,
            "accent4" to 0x8064A2,
            "accent5" to 0x4BACC6,
            "accent6" to 0xF79646,
            "hlink" to 0x0000FF,
            "folHlink" to 0x800080,
        )
    }

    private fun parseDeck(): PptxDeck {
        val presentation = xml("ppt/presentation.xml")
            ?: throw PptxException("not a PowerPoint file")
        val presRoot = presentation.documentElement ?: throw PptxException("not a PowerPoint file")
        val slideSize = presRoot.children(P_NS, "sldSz").firstOrNull()
        presentationW = slideSize?.getAttribute("cx")?.toDoubleOrNull()?.takeIf { it > 0.0 }
            ?: DEFAULT_SLIDE_W
        presentationH = slideSize?.getAttribute("cy")?.toDoubleOrNull()?.takeIf { it > 0.0 }
            ?: DEFAULT_SLIDE_H
        themeColors = parseTheme()
        val masterPath = findMasterPath()
        if (masterPath != null) {
            masterStyles = parseMasterStyles(masterPath)
            masterData = parsePartShapes(masterPath, emptyList(), slideMode = false)
        }
        val slidePaths = slidePaths(presRoot)
        if (slidePaths.isEmpty()) throw PptxException("no slides found")
        val slides = slidePaths.map { path -> parseSlide(path) }
        return PptxDeck(presentationW, presentationH, slides)
    }

    private fun slidePaths(presRoot: Element): List<String> {
        val paths = ArrayList<String>()
        val rels = relsOf("ppt/presentation.xml")
        val list = presRoot.children(P_NS, "sldIdLst").firstOrNull()
        list?.children(P_NS, "sldId")?.forEach { el ->
            val rid = el.getAttributeNS(R_NS, "id").ifBlank { el.getAttribute("r:id") }
            val target = rels[rid]?.target ?: return@forEach
            if (entries.containsKey(target)) paths.add(target)
        }
        if (paths.isNotEmpty()) return paths
        val pattern = Regex("ppt/slides/slide(\\d+)\\.xml")
        return entries.keys
            .mapNotNull { name -> pattern.matchEntire(name)?.let { name to (it.groupValues[1].toIntOrNull() ?: 0) } }
            .sortedBy { it.second }
            .map { it.first }
    }

    private fun findMasterPath(): String? {
        val pattern = Regex("ppt/slideMasters/slideMaster(\\d+)\\.xml")
        return entries.keys
            .mapNotNull { name -> pattern.matchEntire(name)?.let { name to (it.groupValues[1].toIntOrNull() ?: 0) } }
            .sortedBy { it.second }
            .firstOrNull()
            ?.first
    }

    private fun parseSlide(path: String): PptxSlide {
        val rels = relsOf(path)
        val layoutPath = rels.values.firstOrNull { it.type.endsWith("/slideLayout") }?.target
        val layout = if (layoutPath != null && entries.containsKey(layoutPath)) parseLayout(layoutPath) else null
        val lookup = ArrayList<PlaceholderDef>()
        layout?.placeholders?.let { lookup.addAll(it) }
        masterData?.placeholders?.let { lookup.addAll(it) }
        val own = parsePartShapes(path, lookup, slideMode = true)
        val elements = ArrayList<PptxElement>()
        masterData?.elements?.let { elements.addAll(it) }
        layout?.elements?.let { elements.addAll(it) }
        elements.addAll(own.elements)
        return PptxSlide(
            background = own.background ?: layout?.background ?: masterData?.background,
            elements = elements,
        )
    }

    private fun parseLayout(path: String): PartShapes {
        layoutCache[path]?.let { return it }
        val lookup = masterData?.placeholders.orEmpty()
        val parsed = parsePartShapes(path, lookup, slideMode = false)
        layoutCache[path] = parsed
        return parsed
    }

    private fun parsePartShapes(
        path: String,
        placeholderLookup: List<PlaceholderDef>,
        slideMode: Boolean,
    ): PartShapes {
        val doc = xml(path) ?: return PartShapes(null, emptyList(), emptyList())
        val root = doc.documentElement ?: return PartShapes(null, emptyList(), emptyList())
        val background = parseBackground(root)
        val placeholders = ArrayList<PlaceholderDef>()
        val elements = ArrayList<PptxElement>()
        val context = PartContext(relsOf(path))
        val slideTree = root.children(P_NS, "cSld").firstOrNull()
            ?.children(P_NS, "spTree")?.firstOrNull()
        if (slideTree != null) {
            parseShapeChildren(
                parent = slideTree,
                context = context,
                transform = Transform.IDENTITY,
                placeholderLookup = placeholderLookup,
                slideMode = slideMode,
                placeholdersOut = placeholders,
                elementsOut = elements,
            )
        }
        return PartShapes(background, placeholders, elements)
    }

    private fun parseShapeChildren(
        parent: Element,
        context: PartContext,
        transform: Transform,
        placeholderLookup: List<PlaceholderDef>,
        slideMode: Boolean,
        placeholdersOut: MutableList<PlaceholderDef>,
        elementsOut: MutableList<PptxElement>,
    ) {
        for (child in parent.childElements()) {
            when (child.localName) {
                "sp" -> parseShape(
                    child, context, transform, placeholderLookup, slideMode,
                    placeholdersOut, elementsOut,
                )
                "pic" -> parsePicture(child, context, transform)?.let { elementsOut.add(it) }
                "cxnSp" -> parseConnector(child, context, transform)?.let { elementsOut.add(it) }
                "graphicFrame" -> parseGraphicFrame(child, context, transform)?.let { elementsOut.add(it) }
                "grpSp" -> {
                    val groupTransform = groupTransform(child, transform) ?: transform
                    parseShapeChildren(
                        child, context, groupTransform, placeholderLookup, slideMode,
                        placeholdersOut, elementsOut,
                    )
                }
            }
        }
    }

    private fun parseShape(
        sp: Element,
        context: PartContext,
        transform: Transform,
        placeholderLookup: List<PlaceholderDef>,
        slideMode: Boolean,
        placeholdersOut: MutableList<PlaceholderDef>,
        elementsOut: MutableList<PptxElement>,
    ) {
        val nonVisual = sp.children(P_NS, "nvSpPr").firstOrNull()
        val nvPr = nonVisual?.children(P_NS, "nvPr")?.firstOrNull()
        val ph = nvPr?.children(P_NS, "ph")?.firstOrNull()
        val phType = ph?.let { it.getAttribute("type").ifBlank { "obj" } }
        val phIdx = ph?.getAttribute("idx")?.toIntOrNull()
        val spPr = sp.children(P_NS, "spPr").firstOrNull()
        val xfrm = parseXfrm(spPr?.children(A_NS, "xfrm")?.firstOrNull())
        val ownBox = xfrm?.box
        val matchedPlaceholder = if (ph != null) {
            lookupPlaceholder(placeholderLookup, phType ?: "obj", phIdx)
        } else {
            null
        }
        val inheritedBox = if (ownBox == null && ph != null) {
            matchedPlaceholder?.box ?: defaultPlaceholderBox(phType ?: "obj")
        } else {
            null
        }
        val rawBox = ownBox ?: inheritedBox ?: return
        val box = if (ownBox != null) transform.apply(ownBox) else rawBox
        val rotation = xfrm?.rotationDeg ?: 0f
        val txBody = sp.children(P_NS, "txBody").firstOrNull()
        if (ph != null) {
            val ownStyles = parsePlaceholderStyles(txBody)
            val effectiveStyles = masterStyles.forKind(styleKindFor(phType)).mergedWith(ownStyles)
            placeholdersOut.add(PlaceholderDef(phType ?: "obj", phIdx, rawBox, effectiveStyles))
            if (!slideMode) return
        }
        val styleEl = sp.children(P_NS, "style").firstOrNull()
        val fill = shapeFill(spPr, styleEl)
        val line = shapeLine(spPr, styleEl)
        val geometry = shapeGeometry(spPr)
        val styled = if (ph != null && matchedPlaceholder?.textStyles != null) {
            matchedPlaceholder.textStyles
        } else {
            masterStyles.forKind(styleKindFor(phType))
        }
        val text = parseText(txBody, styled, fontRefColor(styleEl))
        if (fill == null && line == null && text == null) return
        elementsOut.add(
            PptxElement.Shape(
                box = box,
                rotationDeg = rotation,
                fill = fill,
                lineColor = line?.first,
                lineWidthEmu = line?.second ?: 12700.0,
                geometry = geometry,
                text = text,
            ),
        )
    }

    private class Stroke(val first: Int, val second: Double)

    private fun shapeLine(spPr: Element?, styleEl: Element?): Stroke? {
        val ln = spPr?.children(A_NS, "ln")?.firstOrNull()
        if (ln != null) {
            for (child in ln.childElements()) {
                when (child.localName) {
                    "solidFill" -> {
                        val color = parseColorElement(child.childElements().firstOrNull()) ?: return null
                        val width = ln.getAttribute("w").toDoubleOrNull() ?: 12700.0
                        return Stroke(color, width)
                    }
                    "noFill" -> return null
                }
            }
        }
        val lnRef = styleEl?.children(A_NS, "lnRef")?.firstOrNull() ?: return null
        if ((lnRef.getAttribute("idx").toIntOrNull() ?: 0) <= 0) return null
        val color = lnRef.childElements().firstOrNull()?.let { parseColorElement(it) } ?: return null
        return Stroke(color, 12700.0)
    }

    private fun shapeFill(spPr: Element?, styleEl: Element?): Int? {
        if (spPr != null) {
            for (child in spPr.childElements()) {
                when (child.localName) {
                    "solidFill" -> return parseColorElement(child.childElements().firstOrNull())
                    "gradFill" -> return gradientFirstColor(child)
                    "noFill" -> return null
                }
            }
        }
        val fillRef = styleEl?.children(A_NS, "fillRef")?.firstOrNull() ?: return null
        if ((fillRef.getAttribute("idx").toIntOrNull() ?: 0) <= 0) return null
        return fillRef.childElements().firstOrNull()?.let { parseColorElement(it) }
    }

    private fun shapeGeometry(spPr: Element?): PptxElement.ShapeGeometry {
        val preset = spPr?.children(A_NS, "prstGeom")?.firstOrNull()?.getAttribute("prst").orEmpty()
        return when (preset) {
            "roundRect" -> PptxElement.ShapeGeometry.ROUND_RECT
            "ellipse", "circle" -> PptxElement.ShapeGeometry.ELLIPSE
            else -> PptxElement.ShapeGeometry.RECT
        }
    }

    private fun parsePicture(pic: Element, context: PartContext, transform: Transform): PptxElement.Picture? {
        val spPr = pic.children(P_NS, "spPr").firstOrNull()
        val xfrm = parseXfrm(spPr?.children(A_NS, "xfrm")?.firstOrNull()) ?: return null
        val blipFill = pic.children(P_NS, "blipFill").firstOrNull() ?: return null
        val blip = blipFill.children(A_NS, "blip").firstOrNull() ?: return null
        val embed = blip.getAttributeNS(R_NS, "embed").ifBlank { blip.getAttributeNS(R_NS, "link") }
        if (embed.isBlank()) return null
        val target = context.rels[embed]?.target ?: return null
        val data = entries[target] ?: return null
        val srcRect = blipFill.children(A_NS, "srcRect").firstOrNull()
        val crop = PptxCrop(
            left = (srcRect?.getAttribute("l")?.toFloatOrNull() ?: 0f) / 100000f,
            top = (srcRect?.getAttribute("t")?.toFloatOrNull() ?: 0f) / 100000f,
            right = (srcRect?.getAttribute("r")?.toFloatOrNull() ?: 0f) / 100000f,
            bottom = (srcRect?.getAttribute("b")?.toFloatOrNull() ?: 0f) / 100000f,
        )
        return PptxElement.Picture(
            box = transform.apply(xfrm.box),
            rotationDeg = xfrm.rotationDeg,
            data = data,
            crop = crop,
            flipH = xfrm.flipH,
            flipV = xfrm.flipV,
        )
    }

    private fun parseConnector(cxn: Element, context: PartContext, transform: Transform): PptxElement.Line? {
        val spPr = cxn.children(P_NS, "spPr").firstOrNull()
        val xfrm = parseXfrm(spPr?.children(A_NS, "xfrm")?.firstOrNull()) ?: return null
        val styleEl = cxn.children(P_NS, "style").firstOrNull()
        val ln = spPr?.children(A_NS, "ln")?.firstOrNull()
        var color: Int? = null
        if (ln != null) {
            for (child in ln.childElements()) {
                when (child.localName) {
                    "solidFill" -> color = parseColorElement(child.childElements().firstOrNull())
                    "noFill" -> return null
                }
            }
        }
        if (color == null) {
            val lnRef = styleEl?.children(A_NS, "lnRef")?.firstOrNull()
            if (lnRef != null && (lnRef.getAttribute("idx").toIntOrNull() ?: 0) > 0) {
                color = lnRef.childElements().firstOrNull()?.let { parseColorElement(it) }
            }
        }
        val lineColor = color ?: return null
        val width = ln?.getAttribute("w")?.toDoubleOrNull() ?: 12700.0
        return PptxElement.Line(
            box = transform.apply(xfrm.box),
            rotationDeg = xfrm.rotationDeg,
            color = lineColor,
            widthEmu = width * transform.scale(),
            flipH = xfrm.flipH,
            flipV = xfrm.flipV,
        )
    }

    private fun parseGraphicFrame(
        frame: Element,
        context: PartContext,
        transform: Transform,
    ): PptxElement.Table? {
        val xfrmEl = frame.children(P_NS, "xfrm").firstOrNull()
            ?: frame.children(A_NS, "xfrm").firstOrNull()
        val xfrm = parseXfrm(xfrmEl) ?: return null
        val tbl = frame.getElementsByTagNameNS(A_NS, "tbl").item(0) as? Element ?: return null
        val columns = tbl.children(A_NS, "tblGrid").firstOrNull()
            ?.children(A_NS, "gridCol")
            ?.map { it.getAttribute("w").toDoubleOrNull() ?: 0.0 }
            ?.takeIf { it.isNotEmpty() } ?: return null
        val rows = ArrayList<PptxTableRow>()
        for (tr in tbl.children(A_NS, "tr")) {
            val rowHeight = tr.getAttribute("h").toDoubleOrNull() ?: 0.0
            val cells = ArrayList<PptxTableCell>()
            for (tc in tr.children(A_NS, "tc")) {
                val gridSpan = (tc.getAttribute("gridSpan").toIntOrNull() ?: 1).coerceAtLeast(1)
                val rowSpan = (tc.getAttribute("rowSpan").toIntOrNull() ?: 1).coerceAtLeast(1)
                val merged = tc.getAttribute("hMerge") == "1" || tc.getAttribute("vMerge") == "1"
                val tcPr = tc.children(A_NS, "tcPr").firstOrNull()
                val fill = tcPr?.children(A_NS, "solidFill")?.firstOrNull()
                    ?.let { parseColorElement(it.childElements().firstOrNull()) }
                val text = parseText(
                    tc.children(A_NS, "txBody").firstOrNull(),
                    masterStyles.other,
                    fontRefColor(null),
                )
                cells.add(PptxTableCell(fill, text, gridSpan, rowSpan, merged))
            }
            rows.add(PptxTableRow(rowHeight, cells))
        }
        if (rows.isEmpty()) return null
        return PptxElement.Table(
            box = transform.apply(xfrm.box),
            rotationDeg = xfrm.rotationDeg,
            columnsEmu = columns,
            rows = rows,
        )
    }

    private fun parseText(txBody: Element?, styles: LevelStyles, fontRef: Int?): PptxText? {
        if (txBody == null) return null
        val bodyPr = txBody.children(A_NS, "bodyPr").firstOrNull()
        val anchor = when (bodyPr?.getAttribute("anchor")) {
            "ctr" -> PptxAnchor.MIDDLE
            "b" -> PptxAnchor.BOTTOM
            else -> PptxAnchor.TOP
        }
        val insetLeft = bodyPr?.getAttribute("lIns")?.toDoubleOrNull() ?: 91440.0
        val insetTop = bodyPr?.getAttribute("tIns")?.toDoubleOrNull() ?: 45720.0
        val insetRight = bodyPr?.getAttribute("rIns")?.toDoubleOrNull() ?: 91440.0
        val insetBottom = bodyPr?.getAttribute("bIns")?.toDoubleOrNull() ?: 45720.0
        val paragraphs = ArrayList<PptxParagraph>()
        val counters = IntArray(9)
        for (p in txBody.children(A_NS, "p")) {
            val pPr = p.children(A_NS, "pPr").firstOrNull()
            val level = (pPr?.getAttribute("lvl")?.toIntOrNull() ?: 0).coerceIn(0, 8)
            val master = styles.level(level)
            val alignAttr = pPr?.getAttribute("algn").orEmpty().ifBlank { null }
            val align = when (alignAttr) {
                "ctr" -> PptxAlign.CENTER
                "r" -> PptxAlign.RIGHT
                "l", "just", "dist" -> PptxAlign.LEFT
                null -> master?.align ?: PptxAlign.LEFT
                else -> PptxAlign.LEFT
            }
            val pDef = pPr?.children(A_NS, "defRPr")?.firstOrNull()
            val runs = ArrayList<PptxRun>()
            for (child in p.childElements()) {
                when (child.localName) {
                    "r", "fld" -> {
                        val rPr = child.children(A_NS, "rPr").firstOrNull()
                        val text = child.children(A_NS, "t").firstOrNull()?.textContent.orEmpty()
                        if (text.isEmpty()) continue
                        runs.add(resolveRun(text, rPr, pDef, master, fontRef))
                    }
                    "br" -> {
                        val rPr = child.children(A_NS, "rPr").firstOrNull()
                        runs.add(resolveRun("\n", rPr, pDef, master, fontRef))
                    }
                }
            }
            val bulletDef = parseBulletElement(pPr) ?: master?.bullet
            val bullet = when (bulletDef) {
                is BulletDef.Char -> bulletDef.ch + " "
                is BulletDef.Number -> {
                    counters[level]++
                    for (k in level + 1 until counters.size) counters[k] = 0
                    counters[level].toString() + ". "
                }
                else -> null
            }
            paragraphs.add(PptxParagraph(align, level, bullet, runs))
        }
        if (paragraphs.isEmpty()) return null
        return PptxText(paragraphs, anchor, insetLeft, insetTop, insetRight, insetBottom)
    }

    private fun resolveRun(
        text: String,
        rPr: Element?,
        pDef: Element?,
        master: LevelStyle?,
        fontRef: Int?,
    ): PptxRun {
        val sizePt = rPr?.getAttribute("sz")?.toDoubleOrNull()?.div(100.0)
            ?: pDef?.getAttribute("sz")?.toDoubleOrNull()?.div(100.0)
            ?: master?.sizePt
            ?: DEFAULT_TEXT_PT
        val bold = boolAttr(rPr, "b") ?: boolAttr(pDef, "b") ?: master?.bold ?: false
        val italic = boolAttr(rPr, "i") ?: boolAttr(pDef, "i") ?: master?.italic ?: false
        val underlineAttr = rPr?.getAttribute("u").orEmpty()
        val underline = underlineAttr.isNotBlank() && underlineAttr != "none"
        val color = solidFillColor(rPr) ?: solidFillColor(pDef) ?: master?.color
            ?: fontRef ?: 0xFF000000.toInt()
        return PptxRun(text, sizePt, bold, italic, underline, color)
    }

    private fun parseBulletElement(parent: Element?): BulletDef? {
        if (parent == null) return null
        for (child in parent.childElements()) {
            when (child.localName) {
                "buNone" -> return BulletDef.None
                "buChar" -> return BulletDef.Char(bulletChar(parent, child.getAttribute("char")))
                "buAutoNum" -> return BulletDef.Number
                "buBlip" -> return BulletDef.Char("•")
            }
        }
        return null
    }

    private fun bulletChar(parent: Element, raw: String): String {
        if (raw.isEmpty()) return "•"
        val font = parent.children(A_NS, "buFont").firstOrNull()?.getAttribute("typeface").orEmpty()
        val symbolFont = font.contains("Wingdings", ignoreCase = true) ||
            font.contains("Webdings", ignoreCase = true) ||
            font.contains("Symbol", ignoreCase = true)
        if (symbolFont) return "•"
        val first = raw[0]
        return if (first.code < 0x20 || first.isSurrogate()) "•" else raw
    }

    private fun parseMasterStyles(masterPath: String): MasterStyles {
        val empty = MasterStyles(emptyLevels(), emptyLevels(), emptyLevels())
        val doc = xml(masterPath) ?: return empty
        val root = doc.documentElement ?: return empty
        val txStyles = root.children(P_NS, "txStyles").firstOrNull() ?: return empty
        return MasterStyles(
            title = parseLevelStyles(txStyles.children(P_NS, "titleStyle").firstOrNull()),
            body = parseLevelStyles(txStyles.children(P_NS, "bodyStyle").firstOrNull()),
            other = parseLevelStyles(txStyles.children(P_NS, "otherStyle").firstOrNull()),
        )
    }

    private fun parsePlaceholderStyles(txBody: Element?): LevelStyles? {
        val lstStyle = txBody?.children(A_NS, "lstStyle")?.firstOrNull() ?: return null
        if (lstStyle.childElements().isEmpty()) return null
        val parsed = parseLevelStyles(lstStyle)
        return if (parsed.levels.any { it != null }) parsed else null
    }

    private fun parseLevelStyles(container: Element?): LevelStyles {
        val levels = arrayOfNulls<LevelStyle>(9)
        if (container != null) {
            val pattern = Regex("lvl([1-9])pPr")
            for (child in container.childElements()) {
                val match = pattern.matchEntire(child.localName) ?: continue
                val index = match.groupValues[1].toInt() - 1
                val defRPr = child.children(A_NS, "defRPr").firstOrNull()
                val sizePt = defRPr?.getAttribute("sz")?.toDoubleOrNull()?.div(100.0)
                val align = when (child.getAttribute("algn")) {
                    "ctr" -> PptxAlign.CENTER
                    "r" -> PptxAlign.RIGHT
                    "l", "just", "dist" -> PptxAlign.LEFT
                    else -> null
                }
                levels[index] = LevelStyle(
                    sizePt = sizePt,
                    bold = boolAttr(defRPr, "b"),
                    italic = boolAttr(defRPr, "i"),
                    color = solidFillColor(defRPr),
                    align = align,
                    bullet = parseBulletElement(child),
                )
            }
        }
        return LevelStyles(levels.toList())
    }

    private fun parseTheme(): Map<String, Int> {
        val themePath = entries.keys
            .mapNotNull { name ->
                Regex("ppt/theme/theme(\\d+)\\.xml").matchEntire(name)?.let { name to (it.groupValues[1].toIntOrNull() ?: 0) }
            }
            .sortedBy { it.second }
            .firstOrNull()?.first ?: return defaultThemeColors()
        val doc = xml(themePath) ?: return defaultThemeColors()
        val scheme = doc.getElementsByTagNameNS(A_NS, "clrScheme").item(0) as? Element
            ?: return defaultThemeColors()
        val colors = HashMap(defaultThemeColors())
        for (slot in scheme.childElements()) {
            val value = parseColorElement(slot.childElements().firstOrNull()) ?: continue
            colors[slot.localName] = value and 0xFFFFFF
        }
        return colors
    }

    private fun parseBackground(root: Element): Int? {
        val bg = root.children(P_NS, "cSld").firstOrNull()
            ?.children(P_NS, "bg")?.firstOrNull() ?: return null
        bg.children(P_NS, "bgPr").firstOrNull()?.let { bgPr ->
            for (child in bgPr.childElements()) {
                when (child.localName) {
                    "solidFill" -> return parseColorElement(child.childElements().firstOrNull())
                    "gradFill" -> return gradientFirstColor(child)
                }
            }
        }
        val bgRef = bg.children(P_NS, "bgRef").firstOrNull() ?: return null
        return bgRef.childElements().firstOrNull()?.let { parseColorElement(it) }
    }

    private fun gradientFirstColor(grad: Element): Int? {
        val stops = grad.getElementsByTagNameNS(A_NS, "gs")
        for (i in 0 until stops.length) {
            val stop = stops.item(i) as? Element ?: continue
            val colorEl = stop.childElements().firstOrNull { it.localName in COLOR_ELEMENTS } ?: continue
            parseColorElement(colorEl)?.let { return it }
        }
        return null
    }

    private fun solidFillColor(parent: Element?): Int? {
        val solid = parent?.children(A_NS, "solidFill")?.firstOrNull() ?: return null
        return parseColorElement(solid.childElements().firstOrNull())
    }

    private fun fontRefColor(styleEl: Element?): Int? {
        val fontRef = styleEl?.children(A_NS, "fontRef")?.firstOrNull() ?: return null
        return parseColorElement(fontRef.childElements().firstOrNull { it.localName in COLOR_ELEMENTS })
    }

    private fun parseColorElement(el: Element?): Int? {
        if (el == null) return null
        val base = when (el.localName) {
            "srgbClr" -> hexColor(el.getAttribute("val"))
            "schemeClr" -> schemeColor(el.getAttribute("val"))
            "sysClr" -> hexColor(el.getAttribute("lastClr")) ?: hexColor(el.getAttribute("val"))
            "prstClr" -> presetColor(el.getAttribute("val"))
            else -> null
        } ?: return null
        var color = base or (0xFF shl 24)
        for (modifier in el.childElements()) color = applyColorModifier(color, modifier)
        return color
    }

    private fun schemeColor(name: String): Int? {
        val key = when (name) {
            "tx1" -> "dk1"
            "bg1" -> "lt1"
            "tx2" -> "dk2"
            "bg2" -> "lt2"
            else -> name
        }
        return themeColors[key] ?: when (name) {
            "tx1", "dk1" -> 0x000000
            "bg1", "lt1" -> 0xFFFFFF
            else -> null
        }
    }

    private fun presetColor(name: String): Int? = when (name.lowercase(Locale.US)) {
        "black" -> 0x000000
        "white" -> 0xFFFFFF
        "red" -> 0xFF0000
        "green" -> 0x008000
        "blue" -> 0x0000FF
        "yellow" -> 0xFFFF00
        "gray", "grey" -> 0x808080
        else -> null
    }

    private fun applyColorModifier(color: Int, el: Element): Int {
        val raw = el.getAttribute("val").toDoubleOrNull() ?: return color
        val factor = raw / 100000.0
        val a = (color ushr 24) and 0xFF
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return when (el.localName) {
            "alpha", "alphaMod" -> {
                val alpha = (a * factor).toInt().coerceIn(0, 255)
                (alpha shl 24) or (color and 0x00FFFFFF)
            }
            "lumMod", "lumOff" -> {
                val hsl = rgbToHsl(r, g, b)
                val l = if (el.localName == "lumMod") hsl[2] * factor else hsl[2] + factor
                val rgb = hslToRgb(hsl[0], hsl[1], l.coerceIn(0.0, 1.0))
                (a shl 24) or (rgb[0] shl 16) or (rgb[1] shl 8) or rgb[2]
            }
            "tint" -> {
                val f = factor.coerceIn(0.0, 1.0)
                val nr = (r * f + 255.0 * (1.0 - f)).roundToInt().coerceIn(0, 255)
                val ng = (g * f + 255.0 * (1.0 - f)).roundToInt().coerceIn(0, 255)
                val nb = (b * f + 255.0 * (1.0 - f)).roundToInt().coerceIn(0, 255)
                (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
            "shade" -> {
                val f = factor.coerceIn(0.0, 1.0)
                val nr = (r * f).roundToInt().coerceIn(0, 255)
                val ng = (g * f).roundToInt().coerceIn(0, 255)
                val nb = (b * f).roundToInt().coerceIn(0, 255)
                (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
            else -> color
        }
    }

    private fun rgbToHsl(r: Int, g: Int, b: Int): DoubleArray {
        val rf = r / 255.0
        val gf = g / 255.0
        val bf = b / 255.0
        val max = maxOf(rf, gf, bf)
        val min = minOf(rf, gf, bf)
        val l = (max + min) / 2.0
        if (max == min) return doubleArrayOf(0.0, 0.0, l)
        val d = max - min
        val s = if (l > 0.5) d / (2.0 - max - min) else d / (max + min)
        var h = when (max) {
            rf -> (gf - bf) / d + (if (gf < bf) 6.0 else 0.0)
            gf -> (bf - rf) / d + 2.0
            else -> (rf - gf) / d + 4.0
        }
        h /= 6.0
        return doubleArrayOf(h, s, l)
    }

    private fun hslToRgb(h: Double, s: Double, l: Double): IntArray {
        if (s == 0.0) {
            val gray = (l * 255.0).toInt().coerceIn(0, 255)
            return intArrayOf(gray, gray, gray)
        }
        val q = if (l < 0.5) l * (1.0 + s) else l + s - l * s
        val p = 2.0 * l - q
        fun hue(t0: Double): Double {
            var t = t0
            if (t < 0.0) t += 1.0
            if (t > 1.0) t -= 1.0
            return when {
                t < 1.0 / 6.0 -> p + (q - p) * 6.0 * t
                t < 1.0 / 2.0 -> q
                t < 2.0 / 3.0 -> p + (q - p) * (2.0 / 3.0 - t) * 6.0
                else -> p
            }
        }
        return intArrayOf(
            (hue(h + 1.0 / 3.0) * 255.0).toInt().coerceIn(0, 255),
            (hue(h) * 255.0).toInt().coerceIn(0, 255),
            (hue(h - 1.0 / 3.0) * 255.0).toInt().coerceIn(0, 255),
        )
    }

    private fun hexColor(value: String?): Int? {
        val raw = value.orEmpty().trim().removePrefix("#")
        if (raw.length != 6) return null
        return raw.toIntOrNull(16)
    }

    private fun boolAttr(el: Element?, name: String): Boolean? {
        if (el == null) return null
        val value = el.getAttribute(name).ifBlank { return null }
        return value == "1" || value.equals("true", ignoreCase = true)
    }

    private fun styleKindFor(phType: String?): StyleKind = when (phType) {
        "title", "ctrTitle" -> StyleKind.TITLE
        "body", "subTitle", "obj" -> StyleKind.BODY
        else -> StyleKind.OTHER
    }

    private fun lookupPlaceholder(lookup: List<PlaceholderDef>, type: String, idx: Int?): PlaceholderDef? {
        if (lookup.isEmpty()) return null
        if (idx != null) {
            lookup.firstOrNull { it.idx == idx && it.type == type }?.let { return it }
            lookup.firstOrNull { it.idx == idx }?.let { return it }
        }
        lookup.firstOrNull { it.type == type }?.let { return it }
        if (type == "title" || type == "ctrTitle") {
            lookup.firstOrNull { it.type == "title" || it.type == "ctrTitle" }?.let { return it }
        }
        if (type == "body" || type == "subTitle" || type == "obj") {
            lookup.firstOrNull { it.type == "body" || it.type == "subTitle" || it.type == "obj" }?.let { return it }
        }
        return null
    }

    private fun defaultPlaceholderBox(type: String): PptxBox {
        val w = presentationW
        val h = presentationH
        return when (type) {
            "title", "ctrTitle" -> PptxBox(0.06 * w, 0.05 * h, 0.88 * w, 0.18 * h)
            "body", "subTitle", "obj" -> PptxBox(0.07 * w, 0.25 * h, 0.86 * w, 0.65 * h)
            else -> PptxBox(0.07 * w, 0.85 * h, 0.86 * w, 0.10 * h)
        }
    }

    private fun parseXfrm(xfrm: Element?): XfrmData? {
        if (xfrm == null) return null
        val off = xfrm.children(A_NS, "off").firstOrNull() ?: return null
        val ext = xfrm.children(A_NS, "ext").firstOrNull() ?: return null
        val x = off.getAttribute("x").toDoubleOrNull() ?: 0.0
        val y = off.getAttribute("y").toDoubleOrNull() ?: 0.0
        val cx = ext.getAttribute("cx").toDoubleOrNull() ?: 0.0
        val cy = ext.getAttribute("cy").toDoubleOrNull() ?: 0.0
        if (cx <= 0.0 || cy <= 0.0) return null
        val rotation = (xfrm.getAttribute("rot").toDoubleOrNull() ?: 0.0) / 60000.0
        val flipH = xfrm.getAttribute("flipH") == "1"
        val flipV = xfrm.getAttribute("flipV") == "1"
        return XfrmData(PptxBox(x, y, cx, cy), rotation.toFloat(), flipH, flipV)
    }

    private fun groupTransform(group: Element, parent: Transform): Transform? {
        val xfrm = group.children(P_NS, "grpSpPr").firstOrNull()
            ?.children(A_NS, "xfrm")?.firstOrNull() ?: return null
        val off = xfrm.children(A_NS, "off").firstOrNull() ?: return null
        val ext = xfrm.children(A_NS, "ext").firstOrNull() ?: return null
        val childOff = xfrm.children(A_NS, "chOff").firstOrNull() ?: return null
        val childExt = xfrm.children(A_NS, "chExt").firstOrNull() ?: return null
        val offX = off.getAttribute("x").toDoubleOrNull() ?: return null
        val offY = off.getAttribute("y").toDoubleOrNull() ?: return null
        val extCx = ext.getAttribute("cx").toDoubleOrNull() ?: return null
        val extCy = ext.getAttribute("cy").toDoubleOrNull() ?: return null
        val chOffX = childOff.getAttribute("x").toDoubleOrNull() ?: return null
        val chOffY = childOff.getAttribute("y").toDoubleOrNull() ?: return null
        val chCx = childExt.getAttribute("cx").toDoubleOrNull() ?: return null
        val chCy = childExt.getAttribute("cy").toDoubleOrNull() ?: return null
        if (chCx <= 0.0 || chCy <= 0.0) return null
        val scaleX = extCx / chCx
        val scaleY = extCy / chCy
        return Transform(
            sx = parent.sx * scaleX,
            sy = parent.sy * scaleY,
            tx = parent.sx * (offX - chOffX * scaleX) + parent.tx,
            ty = parent.sy * (offY - chOffY * scaleY) + parent.ty,
        )
    }

    private fun relsOf(partPath: String): Map<String, Relationship> {
        relsCache[partPath]?.let { return it }
        val dir = partPath.substringBeforeLast('/', "")
        val file = partPath.substringAfterLast('/')
        val relPath = if (dir.isEmpty()) "_rels/$file.rels" else "$dir/_rels/$file.rels"
        val doc = xml(relPath)
        val map = HashMap<String, Relationship>()
        val root = doc?.documentElement
        if (root != null) {
            for (child in root.childElements()) {
                if (child.localName != "Relationship") continue
                if (child.getAttribute("TargetMode").equals("External", ignoreCase = true)) continue
                val id = child.getAttribute("Id")
                val target = child.getAttribute("Target")
                val type = child.getAttribute("Type")
                if (id.isBlank() || target.isBlank()) continue
                map[id] = Relationship(resolvePath(dir, target), type)
            }
        }
        relsCache[partPath] = map
        return map
    }

    private fun resolvePath(baseDir: String, target: String): String {
        val raw = when {
            target.startsWith("/") -> target.trimStart('/')
            baseDir.isEmpty() -> target
            else -> "$baseDir/$target"
        }
        val stack = ArrayList<String>()
        for (part in raw.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> stack.add(part)
            }
        }
        return stack.joinToString("/")
    }

    private fun xml(path: String): Document? {
        documents[path]?.let { return it }
        val bytes = entries[path] ?: return null
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return null
        documents[path] = doc
        return doc
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isExpandEntityReferences = false
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun Element.childElements(): List<Element> {
        val out = ArrayList<Element>()
        var node = firstChild
        while (node != null) {
            if (node is Element) out.add(node)
            node = node.nextSibling
        }
        return out
    }

    private fun Element.children(ns: String, name: String): List<Element> =
        childElements().filter { it.localName == name && it.namespaceURI == ns }
}
