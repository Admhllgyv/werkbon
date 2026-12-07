package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale

object PdfMaker {

    private const val PW = 595f
    private const val PH = 842f
    private const val MARGIN = 28f

    private val primary = Color.parseColor("#0F172A")
    private val accent = Color.parseColor("#2563EB")
    private val lightBg = Color.parseColor("#F8FAFC")
    private val altBg = Color.parseColor("#F1F5F9")
    private val border = Color.parseColor("#CBD5E1")
    private val textDark = Color.parseColor("#1E293B")
    private val textMuted = Color.parseColor("#475569")
    private val white = Color.WHITE

    private val dateFmt = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")

    data class PdfResult(val file: File, val displayName: String)
    data class SignedWorkRow(val date: LocalDate,val start: Int,val end: Int,val pause: Int) {
        init { require(start in 0..1439&&end in 0..1439&&end>start&&pause in 0..720&&pause<end-start) { "İmzalanan saatler geçersiz." } }
        val minutes: Int get() = end-start-pause
    }
    data class PdfSignature(val id: String,val worker: String,val signedWorker: String,val signedProject: String,
        val signer: String,val signedAt: String,val startDate: LocalDate,val endDate: LocalDate,
        val workRows: List<SignedWorkRow>,val png: ByteArray,val legacy: Boolean)

    @Volatile
    var admContextHolder: Context? = null

    fun makePdf(
        ctx: Context,
        state: AppState,
        projectLabel: String,
        weekEntries: List<WorkEntry>,
        weekExpenses: List<Expense>,
        year: Int,
        week: Int,
        outputDirectory: File? = null,
        signatures: List<PdfSignature> = emptyList(),
        excludedSignatures: Int = 0
    ): PdfResult {
        val projEntries = weekEntries.filter { it.project == projectLabel }
        val projExpenses = weekExpenses.filter { it.project == projectLabel }

        val doc = PdfDocument()
        var pageNum = 1

        var page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageNum++).create())
        var canvas = page.canvas

        var y = MARGIN
        y = drawHeader(canvas, state, projectLabel, year, week, y)
        y += 14f

        val dayNamesNl = listOf("Maandag", "Dinsdag", "Woensdag", "Donderdag", "Vrijdag", "Zaterdag", "Zondag")
        val dayOrder = (0..6).associateWith { it + 1 }

        val sorted = projEntries.sortedWith(
            compareBy({ it.worker }, { dayOrder[it.day] ?: 9 })
        )

        y = drawWorkerTable(canvas, state, sorted, dayNamesNl, year, week, y)
        y += 14f

        val sortedExp = projExpenses.sortedBy { dayOrder[it.day] ?: 9 }
        val expWithCode = sortedExp.mapIndexed { idx, e -> e to "Doc ${idx + 1}" }
        if (expWithCode.isNotEmpty()) {
            y = drawExpenseTable(canvas, expWithCode, year, week, y)
            y += 14f
        }

        y = drawSummary(canvas, state, sorted, expWithCode, y)

        doc.finishPage(page)

        // A signature page reproduces the signed rows, not merely a picture under the weekly total.
        // For a cross-week period preserve ALL original rows; only rows in the selected week count toward coverage.
        if(signatures.isNotEmpty()) {
            val coverage=TeamSignatureCoverage.coverage(projEntries,mondayOf(year,week),signatures)
            for(signature in signatures) {
                val bitmap=BitmapFactory.decodeByteArray(signature.png,0,signature.png.size)
                    ?: error("İmza görüntüsü açılamadı.")
                try {
                    val parts=signature.workRows.chunked(14)
                    for((index,part) in parts.withIndex()) {
                        val p=doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(),PH.toInt(),pageNum++).create())
                        val c=p.canvas
                        var yy=drawHeader(c,state,projectLabel,year,week,MARGIN)+17f
                        drawTextBold(c,"Klantakkoord / Digitale handtekening",MARGIN,yy,12f); yy+=16f
                        drawTextBold(c,"Ondertekende uren in deze week: "+signedDuration(coverage.signedMinutes)+" / "+signedDuration(coverage.totalMinutes),MARGIN,yy,9f); yy+=12f
                        drawTextNormal(c,"Alleen de hieronder vermelde uren vallen onder deze handtekening.",MARGIN,yy,8f); yy+=12f
                        if(excludedSignatures>0) {
                            drawTextNormal(c,"Niet opgenomen handtekeningen (niet geverifieerd): "+excludedSignatures,MARGIN,yy,8f,textMuted);yy+=12f
                        }
                        if(signature.startDate<mondayOf(year,week)||signature.endDate>mondayOf(year,week).plusDays(6)) {
                            drawTextNormal(c,"Deze ondertekende periode omvat ook dagen buiten deze week.",MARGIN,yy,8f,textMuted);yy+=12f
                        }
                        yy=signatureText(c,"Project: "+signature.signedProject,yy)
                        yy=signatureText(c,"Medewerker: "+signature.signedWorker+(if(signature.worker!=signature.signedWorker) " (Werkbon: "+signature.worker+")" else ""),yy)
                        yy=signatureText(c,"Ondertekend door: "+signature.signer,yy)
                        yy=signatureText(c,"Periode: "+signature.startDate.format(dateFmt)+" – "+signature.endDate.format(dateFmt),yy)
                        yy=signatureText(c,"Ondertekend (UTC): "+signature.signedAt,yy)
                        yy=signatureText(c,"Referentie: "+signature.id+" · "+(index+1)+"/"+parts.size+(if(signature.legacy) " · Weekhandtekening" else ""),yy)
                        yy+=5f
                        val left=MARGIN
                        val widths=floatArrayOf(125f,100f,100f,100f,PW-2*MARGIN-425f)
                        val heads=listOf("Datum","Start","Pauze","Einde","Netto")
                        drawBackground(c,RectF(left,yy,PW-MARGIN,yy+18f),primary)
                        var xx=left
                        for(i in heads.indices) { drawTextBold(c,heads[i],xx+widths[i]/2,yy+12f,8.5f,white,Paint.Align.CENTER);xx+=widths[i] }
                        yy+=18f
                        for((i,row) in part.withIndex()) {
                            if(i%2==0)drawBackground(c,RectF(left,yy,PW-MARGIN,yy+16f),altBg)
                            val values=listOf(row.date.format(dateFmt),signedClock(row.start),row.pause.toString()+" min",signedClock(row.end),signedDuration(row.minutes))
                            xx=left
                            for(j in values.indices){drawTextNormal(c,values[j],xx+widths[j]/2,yy+11f,8.5f,textDark,Paint.Align.CENTER);xx+=widths[j]}
                            yy+=16f
                        }
                        yy+=13f
                        drawTextBold(c,"Totaal ondertekende periode: "+signedDuration(signature.workRows.sumOf { it.minutes }),MARGIN,yy,9f);yy+=12f
                        if(index==parts.lastIndex) {
                            check(yy+112f<=PH-MARGIN) { "İmza belgesi sayfaya sığmadı." }
                            drawBackground(c,RectF(MARGIN,yy,PW-MARGIN,yy+108f),border,isStroke=true)
                            val scale=minOf((PW-2*MARGIN-16f)/bitmap.width,96f/bitmap.height)
                            val x=MARGIN+8f;val top=yy+6f
                            c.drawBitmap(bitmap,null,RectF(x,top,x+bitmap.width*scale,top+bitmap.height*scale),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                        } else drawTextNormal(c,"Handtekening op de laatste pagina van deze periode.",MARGIN,yy,8f)
                        doc.finishPage(p)
                    }
                } finally { bitmap.recycle() }
            }
        }

        val withImg = expWithCode.filter { it.first.image.isNotEmpty() }
        if (withImg.isNotEmpty()) {
            val chunks = withImg.chunked(4)
            for ((chunkIdx, chunk) in chunks.withIndex()) {
                val p = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageNum++).create())
                val c = p.canvas
                var yy = MARGIN
                yy = drawAttachmentsHeader(c, chunkIdx, yy)
                yy += 10f
                drawImageGrid(c, chunk, yy)
                doc.finishPage(p)
            }
        }

        val outDir = (outputDirectory ?: File(ctx.filesDir, "pdfs")).apply { mkdirs() }
        val cleanProj = projectLabel.replace(" ", "_").replace("(", "").replace(")", "")
        val fname = "Werkbon_W${week}${year}_${cleanProj}.pdf"
        val out = File(outDir, fname)
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()

        return PdfResult(out, fname)
    }

    private fun signedClock(minutes:Int):String=String.format(Locale.ROOT,"%02d:%02d",minutes/60,minutes%60)
    private fun signedDuration(minutes:Int):String=String.format(Locale.ROOT,"%d:%02d u",minutes/60,minutes%60)

    // Wrap measured glyphs, including long unbroken project/signer names; never silently truncate evidence.
    private fun signatureText(c:Canvas,value:String,top:Float):Float {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=8.5f;typeface=Typeface.DEFAULT }
        var remaining=value.map { if(it.isISOControl()) ' ' else it }.joinToString("")
        var y=top
        while(remaining.isNotEmpty()) {
            val count=paint.breakText(remaining,true,PW-2*MARGIN-4f,null).coerceAtLeast(1)
            val length=if(count<remaining.length) remaining.lastIndexOf(' ',count-1).takeIf { it>0 }?.plus(1)?:count else count
            drawTextNormal(c,remaining.take(length).trim(),MARGIN,y,8.5f)
            remaining=remaining.drop(length).trimStart();y+=11f
        }
        return y
    }

    private fun drawTextNormal(canvas: Canvas, text: String, x: Float, y: Float, size: Float = 8f, color: Int = textDark, align: Paint.Align = Paint.Align.LEFT) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.textAlign = align
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText(text, x, y, p)
    }

    private fun drawTextBold(canvas: Canvas, text: String, x: Float, y: Float, size: Float = 8f, color: Int = primary, align: Paint.Align = Paint.Align.LEFT) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.textAlign = align
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(text, x, y, p)
    }

    private fun drawBackground(canvas: Canvas, rect: RectF, color: Int, isStroke: Boolean = false, strokeWidth: Float = 1f) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = if (isStroke) Paint.Style.STROKE else Paint.Style.FILL
        p.color = color
        p.strokeWidth = strokeWidth
        canvas.drawRect(rect, p)
    }

    private fun drawHeader(canvas: Canvas, state: AppState, projectLabel: String, year: Int, week: Int, top: Float): Float {
        val boxH = 105f
        drawBackground(canvas, RectF(MARGIN, top, PW - MARGIN, top + boxH), lightBg)
        drawBackground(canvas, RectF(MARGIN, top, PW - MARGIN, top + boxH), accent, isStroke = true, strokeWidth = 2f)

        var x = MARGIN + 10f
        var yLine = top + 22f

        val logoBmp = loadLogo(state.compLogoPath)
        if (logoBmp != null) {
            val logoSize = 45f
            canvas.drawBitmap(logoBmp, null, RectF(x, top + 20f, x + logoSize, top + 20f + logoSize), null)
            x += logoSize + 12f
        }

        drawTextBold(canvas, state.compName, x, yLine, 11f)
        
        yLine += 16f
        drawTextNormal(canvas, listOf(listOf(state.compStreet, state.compHouseNumber).filter { it.isNotBlank() }.joinToString(" "), listOf(state.compZipCode, state.compCity).filter { it.isNotBlank() }.joinToString(" "), state.compCountry).filter { it.isNotBlank() }.joinToString(", "), x, yLine, 8f, textMuted)
        
        yLine += 13f
        drawTextNormal(canvas, "E-mail: ${state.compEmail} | GSM: ${state.compGsm}", x, yLine, 8f, textMuted)
        
        yLine += 13f
        drawTextNormal(canvas, "BTW: ${state.compBtw}", x, yLine, 8f, textMuted)

        val rightLabelX = PW - MARGIN - 180f
        val rightValueX = PW - MARGIN - 85f
        
        drawTextBold(canvas, "Weeknummer:", rightLabelX, top + 26f, 8.5f)
        drawTextNormal(canvas, "$week ($year)", rightValueX, top + 26f, 8.5f)

        drawTextBold(canvas, "Project:", rightLabelX, top + 52f, 8.5f)
        
        val maxWidth = (PW - MARGIN) - rightValueX - 5f
        val lines = wrapText(projectLabel, maxWidth, 8.5f)
        
        if (lines.isNotEmpty()) {
            drawTextNormal(canvas, lines[0], rightValueX, top + 52f, 8.5f)
        }
        if (lines.size > 1) {
            drawTextNormal(canvas, lines[1], rightValueX, top + 64f, 8.5f)
        }

        return top + boxH
    }

    private fun wrapText(text: String, maxWidth: Float, textSize: Float): List<String> {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.textSize = textSize
        p.typeface = Typeface.DEFAULT
        
        if (p.measureText(text) <= maxWidth) return listOf(text)
        
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var currentLine = ""
        
        for (word in words) {
            val testLine = if (currentLine.isEmpty()) word else "$currentLine $word"
            if (p.measureText(testLine) <= maxWidth) {
                currentLine = testLine
            } else {
                if (currentLine.isNotEmpty()) lines.add(currentLine)
                currentLine = word
            }
        }
        if (currentLine.isNotEmpty()) lines.add(currentLine)
        return lines
    }

    private fun drawWorkerTable(
        canvas: Canvas,
        state: AppState,
        entries: List<WorkEntry>,
        dayNl: List<String>,
        year: Int,
        week: Int,
        top: Float
    ): Float {
        val cols = floatArrayOf(90f, 120f, 55f, 55f, 55f, 165f) 
        val rowH = 18f
        val x0 = MARGIN
        var y = top

        drawBackground(canvas, RectF(x0, y, PW - MARGIN, y + rowH), primary)
        
        val heads = listOf("Medewerker", "Dag", "Start", "Pauze", "Einde", "Uren")
        var x = x0
        for (i in heads.indices) {
            drawTextBold(canvas, heads[i], x + cols[i] / 2f, y + rowH - 6f, 8.5f, white, Paint.Align.CENTER)
            x += cols[i]
        }
        y += rowH

        val mon = mondayOf(year, week)
        for ((idx, e) in entries.withIndex()) {
            val bgColor = if (idx % 2 == 0) white else lightBg
            drawBackground(canvas, RectF(x0, y, PW - MARGIN, y + rowH), bgColor)
            drawBackground(canvas, RectF(x0, y, PW - MARGIN, y + rowH), border, isStroke = true, strokeWidth = 0.5f)

            val d = mon.plusDays(e.day.toLong())
            val dateStr = "${dayNl[e.day]} (${d.format(dateFmt)})"

            var xx = x0

            drawTextBold(canvas, e.worker, xx + 6f, y + rowH - 6f, 8f)
            xx += cols[0]

            drawTextNormal(canvas, dateStr, xx + 6f, y + rowH - 6f, 8f)
            xx += cols[1]

            drawTextNormal(canvas, hm(e.start), xx + cols[2] / 2f, y + rowH - 6f, 8f, textDark, Paint.Align.CENTER); xx += cols[2]
            drawTextNormal(canvas, hm(e.pause), xx + cols[3] / 2f, y + rowH - 6f, 8f, textDark, Paint.Align.CENTER); xx += cols[3]
            drawTextNormal(canvas, hm(e.end), xx + cols[4] / 2f, y + rowH - 6f, 8f, textDark, Paint.Align.CENTER); xx += cols[4]
            
            drawTextNormal(canvas, fmt(e.hours()), xx + cols[5] / 2f, y + rowH - 6f, 8f, textDark, Paint.Align.CENTER)

            y += rowH
        }

        return y
    }

    private fun drawExpenseTable(
        canvas: Canvas,
        items: List<Pair<Expense, String>>,
        year: Int,
        week: Int,
        top: Float
    ): Float {
        val cols = floatArrayOf(70f, 110f, 260f, 100f)
        val rowH = 18f
        var y = top

        drawTextBold(canvas, "Materialen en Kosten:", MARGIN, y, 10f, accent)
        y += 8f

        drawBackground(canvas, RectF(MARGIN, y, PW - MARGIN, y + rowH), altBg)
        drawBackground(canvas, RectF(MARGIN, y, PW - MARGIN, y + rowH), border, isStroke = true, strokeWidth = 0.5f)

        var x = MARGIN + 6f
        drawTextBold(canvas, "Document", x, y + rowH - 6f, 8.5f); x += cols[0]
        drawTextBold(canvas, "Dag", x, y + rowH - 6f, 8.5f); x += cols[1]
        drawTextBold(canvas, "Omschrijving", x, y + rowH - 6f, 8.5f); x += cols[2]
        drawTextBold(canvas, "Bedrag (€)", x, y + rowH - 6f, 8.5f)
        y += rowH

        val dayNl = listOf("Maandag", "Dinsdag", "Woensdag", "Donderdag", "Vrijdag", "Zaterdag", "Zondag")
        val mon = mondayOf(year, week)
        for ((e, code) in items) {
            drawBackground(canvas, RectF(MARGIN, y, PW - MARGIN, y + rowH), white)
            drawBackground(canvas, RectF(MARGIN, y, PW - MARGIN, y + rowH), border, isStroke = true, strokeWidth = 0.5f)

            var xx = MARGIN + 6f
            
            drawTextBold(canvas, code, xx, y + rowH - 6f, 8f); xx += cols[0]

            val d = mon.plusDays(e.day.toLong())
            drawTextNormal(canvas, "${dayNl[e.day]} (${d.format(dateFmt)})", xx, y + rowH - 6f, 8f); xx += cols[1]
            drawTextNormal(canvas, e.category, xx, y + rowH - 6f, 8f); xx += cols[2]
            
            drawTextNormal(canvas, "€%.2f".format(e.amount), xx + cols[3] - 6f, y + rowH - 6f, 8f, textDark, Paint.Align.RIGHT)

            y += rowH
        }
        return y
    }

    private fun drawSummary(
        canvas: Canvas,
        state: AppState,
        entries: List<WorkEntry>,
        expWithCode: List<Pair<Expense, String>>,
        top: Float
    ): Float {
        val workerHours = mutableMapOf<String, Double>()
        for (e in entries) {
            workerHours[e.worker] = (workerHours[e.worker] ?: 0.0) + e.hours()
        }

        // Dinamik kutu yüksekliği (çalışan sayısına göre büyür)
        val workerCount = workerHours.size
        val boxH = 65f + (workerCount * 12f) + 25f 
        
        drawBackground(canvas, RectF(MARGIN, top, PW - MARGIN, top + boxH), lightBg)
        drawBackground(canvas, RectF(MARGIN, top, PW - MARGIN, top + boxH), border, isStroke = true, strokeWidth = 1f)

        var y = top + 18f
        drawTextBold(canvas, "Uren per medewerker:", MARGIN + 10f, y, 8.5f)
        y += 14f

        for ((w, h) in workerHours) {
            drawTextNormal(canvas, "• $w: ${fmt(h)} uur", MARGIN + 14f, y, 8.5f)
            y += 12f
        }
        
        val totalH = workerHours.values.sum()
        val totalCost = expWithCode.sumOf { it.first.amount }

        val rightColX = MARGIN + 280f
        drawTextBold(canvas, "Klantakkoord / Handtekening:", rightColX, top + 18f, 8.5f)

        // İmza çizgisi dinamik yüksekliğe göre en alta çekilir
        val lineY = top + boxH - 30f
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        linePaint.color = Color.parseColor("#94A3B8")
        linePaint.strokeWidth = 1f
        canvas.drawLine(rightColX, lineY, PW - MARGIN - 20f, lineY, linePaint)

        // Alt toplamlar
        drawTextBold(canvas, "Totale uren: ${fmt(totalH)} uur", MARGIN + 10f, top + boxH - 22f, 9f)
        drawTextBold(canvas, "Totale kosten: €%.2f".format(totalCost), MARGIN + 10f, top + boxH - 10f, 9f)

        return top + boxH
    }

    private fun drawAttachmentsHeader(canvas: Canvas, chunkIdx: Int, top: Float): Float {
        val title = if (chunkIdx == 0) "Bijlagen / Bonnetjes:" else "Bijlagen / Bonnetjes (Vervolg):"
        drawTextBold(canvas, title, MARGIN, top + 14f, 11f, accent)
        return top + 14f
    }

    private fun drawImageGrid(canvas: Canvas, items: List<Pair<Expense, String>>, top: Float) {
        val ctx = admContextHolder ?: return
        val cellW = (PW - 2 * MARGIN) / 2f
        val cellH = 360f
        
        for ((i, pair) in items.withIndex()) {
            val (e, code) = pair
            val col = i % 2
            val row = i / 2
            val x = MARGIN + col * cellW
            val y = top + row * cellH

            drawBackground(canvas, RectF(x, y, x + cellW, y + cellH), white)
            drawBackground(canvas, RectF(x, y, x + cellW, y + cellH), border, isStroke = true, strokeWidth = 0.8f)

            val dayNl = listOf("Maandag", "Dinsdag", "Woensdag", "Donderdag", "Vrijdag", "Zaterdag", "Zondag")
            drawTextBold(canvas, "$code - ${e.category} (€%.2f)".format(e.amount), x + 6f, y + 16f, 8.5f)
            drawTextNormal(canvas, dayNl[e.day], x + 6f, y + 28f, 8f, textMuted)

            val imgArea = RectF(x + 5f, y + 34f, x + cellW - 5f, y + cellH - 5f)

            val file = File(receiptsDir(ctx), e.image)
            if (file.exists()) {
                val bmp = decodeSampledBitmapFromFile(file, imgArea.width().toInt(), imgArea.height().toInt())
                
                if (bmp != null) {
                    val scale = minOf(imgArea.width() / bmp.width, imgArea.height() / bmp.height)
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    
                    val imgX = imgArea.left + (imgArea.width() - drawW) / 2f
                    val imgY = imgArea.top + (imgArea.height() - drawH) / 2f
                    
                    val destRect = RectF(imgX, imgY, imgX + drawW, imgY + drawH)
                    
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                    canvas.drawBitmap(bmp, null, destRect, paint)
                    bmp.recycle()
                }
            }
        }
    }

    private fun decodeSampledBitmapFromFile(file: File, reqWidth: Int, reqHeight: Int): Bitmap? {
        val options = BitmapFactory.Options()
        options.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, options)

        var inSampleSize = 1
        if (options.outHeight > reqHeight || options.outWidth > reqWidth) {
            val halfHeight = options.outHeight / 2
            val halfWidth = options.outWidth / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }

        options.inJustDecodeBounds = false
        options.inSampleSize = inSampleSize
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun loadLogo(path: String): Bitmap? {
        if (path.isBlank()) return null
        val f = File(path)
        if (!f.exists()) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Exception) { null }
    }
}
