package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** The approved ADM document identity is independent of the app's selected UI theme.
 * The two orange header rules are derived from the actual visible logo bounds.
 */
internal object AdmPdfGeometry {
    const val WIDTH = 595f
    const val HEIGHT = 842f
    const val MARGIN = 34f
    const val RIGHT = WIDTH - MARGIN
    const val CONTENT = RIGHT - MARGIN
    const val FOOTER = 790f
    const val BODY_LIMIT = 774f
    data class Logo(val left: Float, val top: Float, val width: Float, val height: Float) {
        val right get() = left + width
        val upperOrangeEnd get() = left + right
        val lowerOrangeStart get() = left
        val lowerOrangeEnd get() = right
    }
    fun logo(w: Int, h: Int): Logo {
        require(w > 0 && h > 0)
        val scale = min(118f / w, 68f / h)
        val width = w * scale
        val height = h * scale
        return Logo(MARGIN, 27f + (68f - height) / 2f, width, height)
    }
}

internal fun pdfHours(value: Double): String = String.format(Locale.GERMANY, "%,.2f", value)
internal fun pdfEuro(value: Double): String = "€ " + pdfHours(value)
internal val pdfDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
internal val pdfShortDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM", Locale.ROOT)
internal val pdfDutch: Locale = Locale.forLanguageTag("nl-NL")

internal class AdmPdfStyle(
    ctx: Context, private val state: AppState, private val projectLabel: String,
    private val year: Int, private val week: Int,
    private val minimumProjectTop: Float = 205f,
    private val minimalCustomer: Boolean = false
) : AutoCloseable {
    val navy = Color.rgb(16, 38, 56)
    val orange = Color.rgb(237, 107, 9)
    val ink = Color.rgb(20, 42, 58)
    val muted = Color.rgb(87, 108, 123)
    val light = Color.rgb(242, 245, 247)
    val tint = Color.rgb(248, 250, 252)
    val lineColor = Color.rgb(217, 225, 231)
    val white = Color.WHITE
    val left = AdmPdfGeometry.MARGIN
    val right = AdmPdfGeometry.RIGHT
    val width = AdmPdfGeometry.CONTENT
    private val logoBitmap: Bitmap = loadLogo(ctx, state.compLogoPath)
    private val logoSource: Rect = visibleBounds(logoBitmap)
    val logo = AdmPdfGeometry.logo(logoSource.width(), logoSource.height())
    private val project = resolveProject(state, projectLabel)
    val projectCode = project?.code ?: projectLabel.substringBefore(" - ").trim()
    private val projectName = projectLabel.substringAfter(" - ", projectLabel)
    val customer = customerForProject(state, projectLabel)
    val monday: LocalDate = mondayOf(year, week)
    val reference = projectCode + " / W" + week + "-" + year
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)

    private fun loadLogo(ctx: Context, path: String): Bitmap {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        if (path.isNotBlank()) {
            val file = File(path)
            if (file.isFile) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                while (max(bounds.outWidth, bounds.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1600)
                    options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                BitmapFactory.decodeFile(file.path, options)?.let { return it }
            }
        }
        options.inSampleSize = 1
        return BitmapFactory.decodeResource(ctx.resources, R.drawable.adm_logo, options)
            ?: error("ADM logosu okunamadı.")
    }

    /** Ignore transparent or almost-white outer padding, without altering the logo itself. */
    private fun visibleBounds(bitmap: Bitmap): Rect {
        val row = IntArray(bitmap.width)
        var x0 = bitmap.width; var y0 = bitmap.height; var x1 = -1; var y1 = -1
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
            for (x in row.indices) {
                val c = row[x]
                if (Color.alpha(c) > 20 && minOf(Color.red(c), Color.green(c), Color.blue(c)) < 245) {
                    x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                }
            }
        }
        return if (x1 >= x0 && y1 >= y0) Rect(x0, y0, x1 + 1, y1 + 1)
            else Rect(0, 0, bitmap.width, bitmap.height)
    }

    override fun close() { logoBitmap.recycle() }

    fun rect(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        paint.style = Paint.Style.FILL; paint.color = color
        c.drawRect(x, y, x + w, y + h, paint)
    }
    fun rule(c: Canvas, x: Float, y: Float, x2: Float, y2: Float = y,
             color: Int = lineColor, stroke: Float = .6f) {
        paint.style = Paint.Style.STROKE; paint.color = color; paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.BUTT
        c.drawLine(x, y, x2, y2, paint)
        paint.style = Paint.Style.FILL
    }
    fun text(c: Canvas, value: String, x: Float, baseline: Float, size: Float = 9f,
             strong: Boolean = false, color: Int = ink, align: Paint.Align = Paint.Align.LEFT) {
        paint.style = Paint.Style.FILL; paint.color = color; paint.typeface = if (strong) bold else regular
        paint.textSize = size; paint.textAlign = align
        c.drawText(value, x, baseline, paint)
    }
    fun measure(value: String, size: Float, strong: Boolean = false): Float {
        paint.textSize = size; paint.typeface = if (strong) bold else regular
        return paint.measureText(value)
    }
    /** Measured wrapping also splits a long unbroken identifier; no silent ellipses in documents. */
    fun wrap(value: String, maxWidth: Float, size: Float, strong: Boolean = false): List<String> {
        require(maxWidth > 0)
        val result = mutableListOf<String>()
        for (paragraph in value.replace('\r', ' ').split('\n')) {
            var rest = paragraph.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
            if (rest.isEmpty()) { result.add(""); continue }
            while (rest.isNotEmpty()) {
                paint.textSize = size; paint.typeface = if (strong) bold else regular
                val count = paint.breakText(rest, true, maxWidth, null).coerceAtLeast(1)
                val n = if (count < rest.length) rest.lastIndexOf(' ', count - 1).takeIf { it > 0 }?.plus(1) ?: count else count
                result.add(rest.take(n).trim())
                rest = rest.drop(n).trimStart()
            }
        }
        return result
    }
    fun fit(c: Canvas, value: String, x: Float, y: Float, maxWidth: Float, size: Float,
            strong: Boolean = false, color: Int = ink, align: Paint.Align = Paint.Align.LEFT) {
        val actual = min(size, size * maxWidth / measure(value, size, strong).coerceAtLeast(1f))
        text(c, value, x, y, actual, strong, color, align)
    }
    fun label(c: Canvas, value: String, x: Float, y: Float, color: Int = muted,
              align: Paint.Align = Paint.Align.LEFT) = text(c, value, x, y, 7.5f, true, color, align)
    fun money(c: Canvas, value: Double, x: Float, y: Float, maxWidth: Float, size: Float,
              color: Int = ink) = fit(c, pdfEuro(value), x, y, maxWidth, size, true, color, Paint.Align.RIGHT)

    private fun polygon(c: Canvas, color: Int, vararg points: Pair<Float, Float>) {
        val path = Path()
        path.moveTo(points.first().first, points.first().second)
        points.drop(1).forEach { path.lineTo(it.first, it.second) }; path.close()
        paint.style = Paint.Style.FILL; paint.color = color; c.drawPath(path, paint)
    }
    fun header(c: Canvas, title: String, subtitle: String) {
        rect(c, 0f, 0f, AdmPdfGeometry.WIDTH, 7f, navy)
        rect(c, 0f, 0f, logo.upperOrangeEnd, 7f, orange)
        c.drawBitmap(logoBitmap, logoSource, RectF(logo.left, logo.top, logo.right, logo.top + logo.height),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        val x = 300f; val y = 24f; val bottom = 100f; val end = AdmPdfGeometry.WIDTH
        polygon(c, navy, x + 28f to y, end to y, end to bottom, x to bottom, x to y + 28f)
        polygon(c, orange, x + 28f to y, x + 32.24f to y, x + 3f to y + 29.24f,
            x + 3f to bottom, x to bottom, x to y + 28f)
        label(c, "W" + week + " / " + year, right, 43f, Color.rgb(184,201,212), Paint.Align.RIGHT)
        fit(c, title, right, 72f, right - x - 15f, 28f, true, white, Paint.Align.RIGHT)
        fit(c, subtitle, right, 88f, right - x - 15f, 9f, false, Color.rgb(228,235,240), Paint.Align.RIGHT)
        rule(c, left, 112f, right, color = navy, stroke = .8f)
        rule(c, logo.lowerOrangeStart, 112f, logo.lowerOrangeEnd, color = orange, stroke = 2.4f)
    }

    private data class PartyLine(val value: String, val size: Float, val strong: Boolean, val color: Int)
    private val partyX = left + 275f
    private val partyWidth = width - 287f
    private fun address(street: String, number: String, zip: String, city: String): String =
        listOf(listOf(street, number).filter { it.isNotBlank() }.joinToString(" "),
            listOf(zip, city).filter { it.isNotBlank() }.joinToString(" ")).filter { it.isNotBlank() }.joinToString(" · ")
    private fun country(value: String): String = when (value.trim().uppercase(Locale.ROOT)) {
        "BE", "BELGIUM", "BELGIË" -> "België"
        "NL", "NETHERLANDS", "NEDERLAND" -> "Nederland"
        else -> value
    }
    private fun partyLines(own: Boolean): List<PartyLine> {
        fun row(value: String, size: Float = 9.3f, strong: Boolean = false, color: Int = ink) =
            PartyLine(value, size, strong, color)
        return if (own) listOf(
            row(state.compName, 12f, true),
            row(address(state.compStreet, state.compHouseNumber, state.compZipCode, state.compCity)),
            row(listOf(country(state.compCountry), state.compBtw.takeIf { it.isNotBlank() }?.let { "BTW " + it }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")),
            row(state.compEmail, 8.5f, color = muted), row(state.compGsm, 8.5f, color = muted)
        ).filter { it.value.isNotBlank() } else customer?.let {
            if (minimalCustomer) listOf(row(it.name, 11f, true)) else listOf(row(it.name, 11f, true), row(address(it.street, it.houseNumber, it.zipCode, it.city)),
                row(country(it.country)), row(it.btw.takeIf { v -> v.isNotBlank() }?.let { v -> "BTW " + v }.orEmpty(), 8.5f, color = muted))
                .filter { v -> v.value.isNotBlank() }
        } ?: listOf(row("Niet gekoppeld", 11f, true))
    }
    private fun partyHeight(own: Boolean): Float = partyLines(own).sumOf { row ->
        (wrap(row.value, if (own) 260f else partyWidth, row.size, row.strong).size * max(13f, row.size + 2f)).toDouble()
    }.toFloat()
    private val fullProjectTop get() = max(minimumProjectTop, 128f + 15f + max(partyHeight(true), partyHeight(false)) + 8f)
    private fun parties(c: Canvas) {
        for (own in listOf(true, false)) {
            val x = if (own) left else partyX
            label(c, if (own) "OPDRACHTNEMER" else "OPDRACHTGEVER", x, 128f)
            var y = 143f
            for (row in partyLines(own)) {
                for (line in wrap(row.value, if (own) 260f else partyWidth, row.size, row.strong)) {
                    text(c, line, x, y, row.size, row.strong, row.color)
                    y += max(13f, row.size + 2f)
                }
            }
        }
    }
    private val projectHeight: Float get() = maxOf(45f,
        22f + wrap(projectName, 218f, 14f, true).size * 15f,
        22f + wrap(projectCode, 107f, 12f, true).size * 14f)
    private fun projectBand(c: Canvas, y: Float) {
        val h = projectHeight
        rect(c, left, y, width, h, light); rect(c, left, y, 3f, h, orange)
        label(c, "PROJECT", left + 12f, y + 13f)
        wrap(projectName, 218f, 14f, true).forEachIndexed { i, s -> text(c, s, left + 12f, y + 30f + i * 15f, 14f, true) }
        rule(c, left + 236f, y + 8f, left + 236f, y + h - 8f)
        label(c, "PROJECTNUMMER", left + 248f, y + 13f)
        wrap(projectCode, 107f, 12f, true).forEachIndexed { i, s -> text(c, s, left + 248f, y + 30f + i * 14f, 12f, true) }
        rule(c, left + 357f, y + 8f, left + 357f, y + h - 8f)
        label(c, "PERIODE", left + 369f, y + 13f)
        text(c, "Week " + week + " · " + year, left + 369f, y + 27f, 10.5f, true)
        text(c, monday.format(pdfShortDate) + " – " + monday.plusDays(6).format(pdfDate), left + 369f, y + 39f, 8.3f, color = muted)
    }
    fun projectTop(full: Boolean) = if (full) fullProjectTop else 124f
    fun contentTop(full: Boolean) = projectTop(full) + projectHeight + 10f
    fun drawBase(c: Canvas, title: String, subtitle: String, full: Boolean) {
        header(c, title, subtitle)
        if (full) parties(c)
        projectBand(c, projectTop(full))
    }
    fun section(c: Canvas, number: String, title: String, top: Float, detail: String = "") {
        text(c, number, left, top + 8f, 9f, true, orange)
        text(c, title, left + 22f, top + 8f, 11f, true)
        if (detail.isNotBlank()) fit(c, detail, right, top + 8f, 180f, 8.3f, false, muted, Paint.Align.RIGHT)
    }
    fun footer(c: Canvas, type: String, page: Int, total: Int) {
        rule(c, left, AdmPdfGeometry.FOOTER, right, color = navy, stroke = .8f)
        rule(c, left, AdmPdfGeometry.FOOTER, left + 69f, color = orange, stroke = 2.1f)
        fit(c, state.compName, left, 807f, 250f, 9f, true)
        val web = if (state.compName.uppercase(Locale.ROOT).replace("-", " ").contains("ADM TECHNICS")) "admtechnics.be" else state.compEmail
        fit(c, listOf(web, state.compBtw).filter { it.isNotBlank() }.joinToString(" · "), left, 820f, 250f, 8.2f, color = muted)
        fit(c, type + " / " + reference, right, 807f, 250f, 8.1f, color = muted, align = Paint.Align.RIGHT)
        text(c, String.format(Locale.ROOT, "%02d / %02d", page, total), right, 820f, 8.4f, true, ink, Paint.Align.RIGHT)
    }
}

internal class AdmPdfTable(
    private val style: AdmPdfStyle, private val widths: List<Float>,
    private val headers: List<String>, private val aligns: List<Paint.Align>,
    val headerHeight: Float = 21f, private val rowMinHeight: Float = 17f
) {
    init {
        require(widths.size == headers.size && headers.size == aligns.size)
        require(kotlin.math.abs(widths.sum() - style.width) < .1f)
    }
    fun rowHeight(row: List<String>): Float {
        require(row.size == widths.size)
        return max(rowMinHeight, row.indices.maxOf { i ->
            style.wrap(row[i], widths[i] - 16f, 9f, i == row.lastIndex).size * 11f + 5f
        })
    }
    private fun anchor(x: Float, w: Float, align: Paint.Align) =
        when (align) { Paint.Align.RIGHT -> x + w - 8f; Paint.Align.CENTER -> x + w / 2f; else -> x + 8f }
    fun header(c: Canvas, y: Float) {
        style.rect(c, style.left, y, style.width, headerHeight, style.navy)
        style.rect(c, style.left, y, 3f, headerHeight, style.orange)
        var x = style.left
        for (i in headers.indices) {
            style.fit(c, headers[i], anchor(x, widths[i], aligns[i]), y + headerHeight / 2f + 3.1f,
                widths[i] - 16f, 8.1f, true, style.white, aligns[i]); x += widths[i]
        }
    }
    fun row(c: Canvas, y: Float, row: List<String>, index: Int) {
        val h = rowHeight(row)
        if (index % 2 == 0) style.rect(c, style.left, y, style.width, h, style.tint)
        var x = style.left
        for (i in row.indices) {
            val strong = i == row.lastIndex
            val lines = style.wrap(row[i], widths[i] - 16f, 9f, strong)
            val baseline = y + (h - (lines.size - 1) * 11f) / 2f + 3.2f
            lines.forEachIndexed { j, s -> style.text(c, s, anchor(x, widths[i], aligns[i]), baseline + j * 11f, 9f, strong, style.ink, aligns[i]) }
            x += widths[i]
        }
        style.rule(c, style.left, y + h, style.right, stroke = .45f)
    }
}

/** Plan before opening PdfDocument: every page has a known footer and every block is checked
 * against the body boundary. The same renderer can be exercised on a Bitmap in JVM tests.
 */
internal class AdmPdfPages(val style: AdmPdfStyle) : AutoCloseable {
    internal class Page(val title: String, val subtitle: String, val footer: String, val full: Boolean, var y: Float) {
        val blocks = mutableListOf<(Canvas) -> Unit>()
    }
    val pages = mutableListOf<Page>()
    fun page(title: String, subtitle: String, footer: String, full: Boolean = false): Page {
        val page = Page(title, subtitle, footer, full, style.contentTop(full))
        require(page.y <= AdmPdfGeometry.BODY_LIMIT - 24f) { "Documentkop te lang." }
        pages.add(page)
        return page
    }
    fun add(page: Page, height: Float, render: (Canvas, Float) -> Unit) {
        require(height >= 0f && page.y + height <= AdmPdfGeometry.BODY_LIMIT + .01f) { "PDF-inhoud past niet op deze pagina." }
        val top = page.y; page.blocks.add { c -> render(c, top) }; page.y += height
    }
    fun draw(c: Canvas, index: Int) {
        val p = pages[index]
        c.drawColor(Color.WHITE)
        style.drawBase(c, p.title, p.subtitle, p.full)
        p.blocks.forEach { it(c) }
        style.footer(c, p.footer, index + 1, pages.size)
    }
    fun write(output: OutputStream) {
        require(pages.isNotEmpty())
        val doc = PdfDocument()
        try {
            for (i in pages.indices) {
                val p = doc.startPage(PdfDocument.PageInfo.Builder(AdmPdfGeometry.WIDTH.toInt(), AdmPdfGeometry.HEIGHT.toInt(), i+1).create())
                try { draw(p.canvas, i) } finally { doc.finishPage(p) }
            }
            doc.writeTo(output)
        } finally { doc.close() }
    }
    override fun close() { style.close() }
}

/** The normal table pages share a continuation header. Long lists never write below the footer. */
internal class AdmPdfFlow(private val plan: AdmPdfPages, private val title: String,
                          private val subtitle: String, private val footer: String) {
    private val style get() = plan.style
    var current = plan.page(title, subtitle, footer, true)
        private set
    fun next(): AdmPdfPages.Page = plan.page(title, subtitle, footer).also { current = it }
    fun room(height: Float) {
        if (current.y + height > AdmPdfGeometry.BODY_LIMIT) next()
        require(current.y + height <= AdmPdfGeometry.BODY_LIMIT + .01f) { "PDF-blok te lang voor één pagina." }
    }
    fun block(height: Float, render: (Canvas, Float) -> Unit) {
        room(height); plan.add(current, height, render)
    }
    fun table(number: String, title: String, detail: String, table: AdmPdfTable, rows: List<List<String>>) {
        val data = if (rows.isEmpty()) listOf<List<String>>() else rows
        var i = 0
        do {
            val nextHeight = data.getOrNull(i)?.let(table::rowHeight) ?: 0f
            room(17f + table.headerHeight + nextHeight)
            val continued = i > 0
            plan.add(current, 17f + table.headerHeight) { c, y ->
                style.section(c, number, title + if (continued) " (vervolg)" else "", y, detail)
                table.header(c, y + 17f)
            }
            while (i < data.size) {
                val row = data[i]; val index = i; val h = table.rowHeight(row)
                if (current.y + h > AdmPdfGeometry.BODY_LIMIT) break
                plan.add(current, h) { c, y -> table.row(c, y, row, index) }
                i++
            }
            if (i < data.size) next()
        } while (i < data.size)
        if (current.y + 8f <= AdmPdfGeometry.BODY_LIMIT) plan.add(current, 8f) { _, _ -> }
    }
}
