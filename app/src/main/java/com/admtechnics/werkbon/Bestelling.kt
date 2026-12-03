package com.admtechnics.werkbon

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper

data class Bestelling(val order: String, val project: String, val week: Int, val amount: Double) {
    val reference get() = "$order / $project"
}

object BestellingReader {
    fun parse(text: String): Bestelling {
        val ref = Regex("Bestellingsnr\\s*:\\s*(BE\\d+)\\s*/\\s*(E\\d+)", RegexOption.IGNORE_CASE).find(text) ?: error("Bestellingsnr bulunamadı")
        val weeks = Regex("\\bweek\\s+(\\d{1,2})\\b", RegexOption.IGNORE_CASE).findAll(text).map { it.groupValues[1].toInt() }.distinct().toList()
        val week = weeks.singleOrNull()?.takeIf { it in 1..53 } ?: error("Çalışma haftası belirsiz")
        val amounts = Regex("Totaalbedrag\\s*:\\s*€\\s*([0-9.]+,[0-9]{2})", RegexOption.IGNORE_CASE).findAll(text).toList()
        val amount = amounts.singleOrNull()?.groupValues?.get(1)?.replace(".", "")?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: error("Toplam tutar belirsiz")
        return Bestelling(ref.groupValues[1].uppercase(), ref.groupValues[2].uppercase(), week, amount)
    }
    fun read(context: Context, uri: Uri): Bestelling {
        PDFBoxResourceLoader.init(context.applicationContext)
        val stream = context.contentResolver.openInputStream(uri) ?: error("PDF açılamadı")
        return stream.use { input -> PDDocument.load(input).use { doc ->
            parse(PDFTextStripper().apply { sortByPosition = true }.getText(doc))
        } }
    }
}
