package com.admtechnics.werkbon

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.Locale

data class Bestelling(val order: String, val project: String, val week: Int, val amount: Double, val year: Int? = null) {
    val reference get() = "$order / $project"
}

internal fun Bestelling.matchesInvoice(state:AppState, project:Project, year:Int, week:Int, subtotal:Double, reference:String):Boolean =
    order.matches(Regex("BE[0-9]+"))&&this.project.matches(Regex("E[0-9]+"))&&
        state.projectsForCode(this.project).singleOrNull()==project&&this.week==week&&
        (this.year==null||this.year==year)&&amount.isFinite()&&amount>0&&subtotal.isFinite()&&
        kotlin.math.abs(subtotal-amount)<.005&&reference.trim().equals(this.reference,true)

object BestellingReader {
    private const val MAX_MAIL_PDF = 3 * 1024 * 1024
    fun parse(text: String): Bestelling {
        require(text.length <= 200_000) { "Bestelling metni çok uzun." }
        val refs = Regex("Bestellingsnr\\s*:\\s*(BE\\d+)\\s*/\\s*(E\\d+)", RegexOption.IGNORE_CASE)
            .findAll(text).map { it.groupValues[1].uppercase(Locale.ROOT) to it.groupValues[2].uppercase(Locale.ROOT) }.distinct().toList()
        val ref = refs.singleOrNull() ?: error("Bestellingsnr bulunamadı veya belirsiz")
        val weeks = Regex("\\bweek\\s+(\\d{1,2})\\b", RegexOption.IGNORE_CASE).findAll(text).map { it.groupValues[1].toInt() }.distinct().toList()
        val week = weeks.singleOrNull()?.takeIf { it in 1..53 } ?: error("Çalışma haftası belirsiz")
        val years = Regex("\\bweek[ \\t]+\\d{1,2}[ \\t]*(?:[-/]|van[ \\t]+)?[ \\t]*(20\\d{2})\\b", RegexOption.IGNORE_CASE)
            .findAll(text).map { it.groupValues[1].toInt() }.distinct().toList()
        require(years.size <= 1) { "Çalışma yılı belirsiz." }
        val year = years.singleOrNull()
        require(year == null || week <= LocalDate.of(year,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)) { "Çalışma haftası geçersiz." }
        val amounts = Regex("Totaalbedrag\\s*:\\s*€\\s*([0-9.]+,[0-9]{2})", RegexOption.IGNORE_CASE).findAll(text).toList()
        val amount = amounts.singleOrNull()?.groupValues?.get(1)?.replace(".", "")?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: error("Toplam tutar belirsiz")
        return Bestelling(ref.first, ref.second, week, amount, year)
    }
    private fun extract(doc:PDDocument):Bestelling {
        require(!doc.isEncrypted && doc.numberOfPages in 1..30) { "Şifreli veya çok sayfalı Bestelling PDF desteklenmiyor." }
        return parse(PDFTextStripper().apply { sortByPosition = true }.getText(doc))
    }
    fun read(context: Context, uri: Uri): Bestelling {
        PDFBoxResourceLoader.init(context.applicationContext)
        val stream = context.contentResolver.openInputStream(uri) ?: error("PDF açılamadı")
        return stream.use { input -> PDDocument.load(input).use(::extract) }
    }
    internal fun readMailPdf(context:Context,bytes:ByteArray):Bestelling {
        require(bytes.size in 5..MAX_MAIL_PDF && bytes.copyOfRange(0,5).toString(Charsets.US_ASCII)=="%PDF-") { "Bestelling PDF eki geçersiz." }
        PDFBoxResourceLoader.init(context.applicationContext)
        return PDDocument.load(bytes).use(::extract)
    }
}
