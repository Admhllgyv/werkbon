package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max

object PdfMaker {
    data class PdfResult(val file: File, val displayName: String)
    data class SignedWorkRow(val date: LocalDate,val start: Int,val end: Int,val pause: Int) {
        init { require(start in 0..1439&&end in 0..1439&&end>start&&pause in 0..720&&pause<end-start) { "İmzalanan saatler geçersiz." } }
        val minutes: Int get() = end-start-pause
    }
    data class PdfSignature(val id: String,val worker: String,val signedWorker: String,val signedProject: String,
        val signer: String,val signedAt: String,val startDate: LocalDate,val endDate: LocalDate,
        val workRows: List<SignedWorkRow>,val png: ByteArray,val legacy: Boolean)

    // Retained for old callers; rendering uses the explicit context, not this mutable reference.
    @Volatile var admContextHolder: Context? = null

    fun makePdf(ctx: Context, state: AppState, projectLabel: String,
        weekEntries: List<WorkEntry>, weekExpenses: List<Expense>, year: Int, week: Int,
        outputDirectory: File? = null, signatures: List<PdfSignature> = emptyList(),
        excludedSignatures: Int = 0): PdfResult {
        val cleanProj = projectLabel.replace(" ", "_").replace("(", "").replace(")", "")
            .replace('/', '_').replace('\\', '_').take(150)
        val fname = "Werkbon_W" + week + year + "_" + cleanProj + ".pdf"
        val dir = outputDirectory ?: File(ctx.filesDir, "pdfs")
        check(dir.mkdirs() || dir.isDirectory) { "PDF klasörü oluşturulamadı." }
        val out = File(dir, fname)
        // Do not truncate an existing PDF if planning or rendering fails.
        val temp = File.createTempFile("werkbon_", ".pdf", dir)
        try {
            workPages(ctx,state,projectLabel,weekEntries,weekExpenses,year,week,signatures,excludedSignatures).use { plan ->
                FileOutputStream(temp).use { output -> plan.write(output); output.fd.sync() }
            }
            java.nio.file.Files.move(temp.toPath(), out.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            return PdfResult(out, fname)
        } finally { temp.delete() }
    }

    internal fun workPages(ctx: Context, state: AppState, projectLabel: String,
        weekEntries: List<WorkEntry>, weekExpenses: List<Expense>, year: Int, week: Int,
        signatures: List<PdfSignature> = emptyList(), excludedSignatures: Int = 0): AdmPdfPages {
        val s = AdmPdfStyle(ctx,state,projectLabel,year,week)
        val plan = AdmPdfPages(s)
        try {
            val entries = weekEntries.filter { it.project == projectLabel }.sortedWith(compareBy({ it.worker }, { it.day }, { it.start }))
            val expenses = weekExpenses.filter { it.project == projectLabel }.sortedBy { it.day }
            val docs = expenses.mapIndexed { i, e -> e to String.format(Locale.ROOT,"Doc %02d",i+1) }
            val withImage = docs.filter { it.first.image.isNotBlank() }
            require(entries.all { it.day in 0..6 } && expenses.all { it.day in 0..6 })
            val left = Paint.Align.LEFT; val center = Paint.Align.CENTER; val right = Paint.Align.RIGHT
            val flow = AdmPdfFlow(plan,"WERKBON","Weekstaat · Manuren & kosten","Werkbon")
            val dates = entries.map { s.monday.plusDays(it.day.toLong()) }
            val dateRange = if (dates.isEmpty()) "" else dates.minOrNull()!!.format(pdfShortDate) + " – " + dates.maxOrNull()!!.format(pdfDate)
            val workTable = AdmPdfTable(s,listOf(88f,153f,66f,66f,66f,s.width-439f),
                listOf("Medewerker","Dag / datum","Start","Pauze","Einde","Uren"),listOf(left,left,center,center,center,right))
            flow.table("01","Gepresteerde uren",dateRange,workTable,entries.map { e ->
                listOf(e.worker, dayNl[e.day]+" "+s.monday.plusDays(e.day.toLong()).format(pdfShortDate),
                    hm(e.start),hm(e.pause),hm(e.end),pdfHours(e.hours()))
            })
            if (docs.isNotEmpty()) {
                val expensesTable = AdmPdfTable(s,listOf(80f,153f,160f,s.width-393f),
                    listOf("Document","Dag / datum","Omschrijving","Bedrag (€)"),listOf(left,left,left,right),19f,16f)
                flow.table("02","Materialen en kosten",docs.size.toString()+" documenten",expensesTable,docs.map { (e,code) ->
                    listOf(code,dayNl[e.day]+" "+s.monday.plusDays(e.day.toLong()).format(pdfShortDate),e.category,pdfEuro(e.amount))
                })
            }
            val workers = entries.groupBy { it.worker }.map { (name, rows) -> name to rows.sumOf { it.hours() } }
            val totalHours = entries.sumOf { it.hours() }
            val totalCost = expenses.sumOf { it.amount }
            val groups = workers.chunked(20).ifEmpty { listOf(emptyList()) }
            groups.forEachIndexed { groupIndex, group ->
                val heights = group.map { (name,_) -> max(22f, s.wrap(name,151f,10f).size*12f+8f) }
                val h = max(73f,26f+heights.sum())
                val final = groupIndex == groups.lastIndex
                flow.block(h+10f) { c, top ->
                    val y = top + 3f; val split = s.left+253f
                    s.rect(c,s.left,y,if(final)253f else s.width,h,s.light)
                    s.label(c,"UREN PER MEDEWERKER"+if(groupIndex>0)" (vervolg)" else "",s.left+11f,y+14f)
                    var rowY=y+20f
                    group.forEachIndexed { i,(name,hours) ->
                        val lines=s.wrap(name,151f,10f)
                        lines.forEachIndexed { j,line -> s.text(c,line,s.left+11f,rowY+13f+j*12f,10f) }
                        s.fit(c,pdfHours(hours)+" uur",s.left+239f,rowY+13f,75f,10.5f,true,align=right)
                        rowY+=heights[i]
                        if(i<group.lastIndex)s.rule(c,s.left+11f,rowY,s.left+239f)
                    }
                    if(final) {
                        s.rect(c,split,y,s.width-253f,h,s.navy);s.rect(c,split,y,3f,h,s.orange)
                        s.label(c,"TOTALE UREN",split+13f,y+15f,s.white)
                        s.fit(c,pdfHours(totalHours),s.right-12f,y+31f,s.right-split-26f,23f,true,s.white,right)
                        s.rule(c,split+13f,y+39f,s.right-12f,color=s.muted)
                        s.label(c,"TOTALE KOSTEN",split+13f,y+57f,s.white)
                        s.money(c,totalCost,s.right-12f,y+57f,s.right-split-110f,15f,s.white)
                    }
                }
            }

            val signatureRequired = s.customer?.workflow?.signatureRequired == true
            val accepted = if (signatureRequired) signatures else emptyList()
            val coverage = if(signatureRequired) TeamSignatureCoverage.coverage(entries,s.monday,accepted) else null
            if (signatureRequired) {
                val result = coverage!!
                val full = result.totalMinutes > 0 && result.signedMinutes == result.totalMinutes && excludedSignatures == 0
                val status = when {
                    full -> "Handtekening: geverifieerd"
                    result.signedMinutes > 0 -> "Handtekening: gedeeltelijk geverifieerd"
                    else -> "Handtekening vereist – ontbreekt of niet geverifieerd"
                }
                flow.block(if(excludedSignatures>0)42f else 30f) { c,y ->
                    s.rect(c,s.left,y+1f,3f,25f,s.orange)
                    s.text(c,status,s.left+9f,y+11f,9f,true)
                    s.text(c,"Ondertekende uren: "+signedDuration(result.signedMinutes)+" / "+signedDuration(result.totalMinutes),s.left+9f,y+23f,8.5f,color=s.muted)
                    if(excludedSignatures>0)s.text(c,"Niet opgenomen (niet geverifieerd): "+excludedSignatures,s.left+9f,y+35f,8.5f,color=s.muted)
                }
            } else if (s.customer == null) {
                flow.block(18f) { c,y -> s.text(c,"Handtekeningvoorkeur niet vastgesteld: opdrachtgever niet gekoppeld.",s.left,y+10f,8.5f,color=s.muted) }
            }
            if(withImage.isNotEmpty()) {
                flow.block(17f) { c,y -> s.text(c,"Bijlagen / bonnetjes: "+withImage.size+" documenten.",s.left,y+10f,8.2f,color=s.muted) }
            }
            for (signature in accepted) appendSignature(plan,signature,coverage!!,excludedSignatures)
            for ((chunkIndex,chunk) in withImage.chunked(4).withIndex()) {
                val p = plan.page("BIJLAGEN","Werkbon · Bonnetjes","Bijlagen")
                plan.add(p,17f) { c,y -> s.section(c,"03","Onderliggende documenten",
                    y,"Documenten "+(chunkIndex*4+1)+" – "+(chunkIndex*4+chunk.size)) }
                // A fixed two-column grid with four original photos at most, using the remaining page height.
                val gap=10f;val cellW=(s.width-gap)/2f
                val cellH=minOf(279f,(AdmPdfGeometry.BODY_LIMIT-p.y-gap)/2f)
                require(cellH>=100f) { "PDF-bijlage past niet." }
                val usedRows=(chunk.size+1)/2
                plan.add(p,usedRows*cellH+(usedRows-1)*gap) { c,y ->
                    for((i,pair) in chunk.withIndex()) {
                        val (e,code)=pair
                        val x=s.left+(i%2)*(cellW+gap);val top=y+(i/2)*(cellH+gap)
                        drawReceipt(ctx,s,c,e,code,x,top,cellW,cellH)
                    }
                }
            }
            return plan
        } catch(e: Throwable) { plan.close(); throw e }
    }

    private fun signedClock(minutes:Int):String=String.format(Locale.ROOT,"%02d:%02d",minutes/60,minutes%60)
    private fun signedDuration(minutes:Int):String=String.format(Locale.ROOT,"%d:%02d u",minutes/60,minutes%60)

    /** Evidence remains the complete original period, including dates outside the selected week.
     * Images are included only after the existing TeamPdfSignatures hash, identity and multiset checks.
     */
    private fun appendSignature(plan: AdmPdfPages, signature: PdfSignature, coverage: TeamSignatureCoverage.Coverage, excluded:Int) {
        val s=plan.style; val right=Paint.Align.RIGHT;val center=Paint.Align.CENTER
        require(signature.workRows.isNotEmpty())
        val meta=mutableListOf(
            "Ondertekende uren in deze week: "+signedDuration(coverage.signedMinutes)+" / "+signedDuration(coverage.totalMinutes),
            "Alleen de hieronder vermelde uren vallen onder deze handtekening.",
            "Project: "+signature.signedProject,
            "Medewerker: "+signature.signedWorker+(if(signature.worker!=signature.signedWorker)" (Werkbon: "+signature.worker+")" else ""),
            "Ondertekend door: "+signature.signer,
            "Periode: "+signature.startDate.format(pdfDate)+" – "+signature.endDate.format(pdfDate),
            "Ondertekend (UTC): "+signature.signedAt,
            "Referentie: "+signature.id+(if(signature.legacy)" · Weekhandtekening" else "")
        )
        if(excluded>0)meta.add("Niet opgenomen handtekeningen (niet geverifieerd): "+excluded)
        if(signature.startDate<s.monday||signature.endDate>s.monday.plusDays(6))meta.add("Deze ondertekende periode omvat ook dagen buiten deze week.")
        val lines=meta.flatMap { s.wrap(it,s.width,8.5f) }
        val table=AdmPdfTable(s,listOf(125f,100f,100f,100f,s.width-425f),listOf("Datum","Start","Pauze","Einde","Netto"),
            listOf(center,center,center,center,right),18f,16f)
        val rows=signature.workRows.map { listOf(it.date.format(pdfDate),signedClock(it.start),it.pause.toString()+" min",signedClock(it.end),signedDuration(it.minutes)) }
        var i=0
        while(i<rows.size) {
            val page=plan.page("HANDTEKENING","Klantakkoord · Geverifieerde periode","Handtekening")
            plan.add(page,17f+lines.size*11f) { c,y ->
                s.section(c,"03","Klantakkoord / Digitale handtekening",y)
                lines.forEachIndexed { index,text -> s.text(c,text,s.left,y+20f+index*11f,8.5f) }
            }
            // Reserve room on every part for the period total and, on the last part, the real signature image.
            val capacity = AdmPdfGeometry.BODY_LIMIT-page.y-table.headerHeight-135f
            require(capacity>=table.rowHeight(rows[i])) { "Ondertekende periode bevat te lange gegevens." }
            plan.add(page,table.headerHeight) { c,y -> table.header(c,y) }
            var used=0f
            while(i<rows.size) {
                val row=rows[i];val index=i;val h=table.rowHeight(row)
                if(used+h>capacity)break
                plan.add(page,h) { c,y -> table.row(c,y,row,index) }
                i++;used+=h
            }
            val last=i==rows.size
            plan.add(page,if(last)130f else 28f) { c,y ->
                s.text(c,"Totaal ondertekende periode: "+signedDuration(signature.workRows.sumOf{it.minutes}),s.left,y+12f,9f,true)
                if(last) {
                    val bitmap=BitmapFactory.decodeByteArray(signature.png,0,signature.png.size)
                        ?: error("İmza görüntüsü açılamadı.")
                    try {
                        val box=RectF(s.left,y+20f,s.right,y+126f)
                        s.rule(c,box.left,box.top,box.right);s.rule(c,box.left,box.bottom,box.right)
                        s.rule(c,box.left,box.top,box.left,box.bottom);s.rule(c,box.right,box.top,box.right,box.bottom)
                        drawFit(c,bitmap,RectF(box.left+8f,box.top+6f,box.right-8f,box.bottom-6f))
                    } finally { bitmap.recycle() }
                } else s.text(c,"Handtekening op de laatste pagina van deze periode.",s.left,y+24f,8.5f,color=s.muted)
            }
        }
    }

    private fun drawFit(c:Canvas, bitmap:Bitmap, area:RectF) {
        val scale=minOf(area.width()/bitmap.width,area.height()/bitmap.height)
        val w=bitmap.width*scale;val h=bitmap.height*scale
        val x=area.centerX()-w/2;val y=area.centerY()-h/2
        c.drawBitmap(bitmap,null,RectF(x,y,x+w,y+h),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
    private fun drawReceipt(ctx:Context,s:AdmPdfStyle,c:Canvas,e:Expense,code:String,x:Float,y:Float,w:Float,h:Float) {
        val end=x+w;val bottom=y+h
        s.rect(c,x,y,w,h,s.white);s.rect(c,x,y,w,37f,s.light);s.rect(c,x,y,3f,37f,s.orange)
        s.rule(c,x,y,end);s.rule(c,x,bottom,end);s.rule(c,x,y,x,bottom);s.rule(c,end,y,end,bottom)
        s.fit(c,code.uppercase(Locale.ROOT)+" / "+e.category,x+9f,y+15f,w-100f,10f,true)
        s.money(c,e.amount,end-9f,y+15f,78f,10.5f)
        s.text(c,dayNl[e.day]+" "+s.monday.plusDays(e.day.toLong()).format(pdfDate),x+9f,y+29f,8f,color=s.muted)
        val area=RectF(x+8f,y+42f,end-8f,bottom-7f)
        val root=receiptsDir(ctx).canonicalFile
        val file=File(root,e.image).canonicalFile
        val bitmap=if(file.toPath().startsWith(root.toPath())&&file.isFile) decodeReceipt(file,area) else null
        if(bitmap==null) {
            s.fit(c,"Afbeelding ontbreekt / onleesbaar",area.centerX(),area.centerY(),area.width()-6f,10f,true,s.muted,Paint.Align.CENTER)
        } else try { drawFit(c,bitmap,area) } finally { bitmap.recycle() }
    }
    private fun decodeReceipt(file:File,area:RectF):Bitmap? {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeFile(file.path,bounds)
        if(bounds.outWidth<=0||bounds.outHeight<=0)return null
        val target=max(area.width(),area.height())*3f
        var sample=1
        while(max(bounds.outWidth,bounds.outHeight)/(sample*2f)>=target)sample*=2
        return BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888})
    }
}
