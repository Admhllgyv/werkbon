package com.admtechnics.werkbon

import java.math.BigDecimal
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale

/** OCR is evidence for an editable proposal, never an instruction to change a saved expense. */
data class ReceiptFields(
    val amount: Double?,
    val receiptDate: LocalDate?,
    val rawText: String,
    val amountAmbiguous: Boolean = false,
    val dateAmbiguous: Boolean = false,
    val currency: String? = null,
    val usedUnlabelledAmount: Boolean = false,
    val creditOrRefund: Boolean = false
) {
    val warnings: List<String> get() = buildList {
        if (creditOrRefund) add("İade veya alacak belgesi olabilir. Tutar pozitif gidere çevrilmedi; belgeyi kontrol edin.")
        else if (currency != null && currency != "EUR") add("Euro dışındaki veya birden fazla para birimindeki tutar otomatik uygulanmaz.")
        else if (amountAmbiguous) add("Birden fazla farklı toplam bulundu. Doğru tutarı fotoğraftan kontrol edin.")
        else if (amount == null) add("Toplam tutar net okunamadı. Tutarı elle girebilirsiniz.")
        else if (usedUnlabelledAmount) add("Toplam başlığı bulunamadı; okunan tek para tutarını kontrol edin.")
        if (dateAmbiguous) add("Fiş tarihi birden fazla şekilde okunuyor. Tarihi fotoğraftan kontrol edin.")
        else if (receiptDate == null) add("Fiş tarihi net okunamadı. Tarihi elle girebilirsiniz.")
    }
}

/** Deliberately conservative TR/NL/FR/EN receipt parsing. Never chooses the largest number. */
object ReceiptFieldsParser {
    private const val MAX_TEXT_LENGTH = 60_000
    private val moneyToken = Regex("(?<![A-Z0-9.,])[-−+]?(?:\\d{1,3}(?:[.,'’\\u00A0 ]\\d{3})+|\\d+)[.,]\\d{2}(?![\\d.,])")
    // Digits may touch either side of a currency code in OCR, but letters may not.
    private val currencyToken = Regex("(?<![A-Z])(EUR|USD|GBP|TRY|TL|CHF|PLN|RON|DKK|SEK|NOK)(?![A-Z])|[€$£₺]")
    private val attachedCurrency = Regex("\\b(EUR|USD|GBP|TRY|TL|CHF|PLN|RON|DKK|SEK|NOK)(?=[-−+]?\\d)")
    private val spacedDecimal = Regex("(\\d)([.,])[ \\t\\u00A0]+(\\d{2})(?!\\d)")
    private val bedragLine = Regex("BEDRAG\\b\\s*:?[ \\t]*(.*)")
    private val amountExclusion = Regex("\\b(SUB[ -]*TOTAL|SUBTOTAAL|SOUS[ -]?TOTAL|ARA\\s+TOPLAM|TOTAL\\s+H[ .]?T|TOTAAL\\s+EXCL\\w*|CHANGE|WISSELGELD|TERUG|PARA\\s+USTU|MONNAIE|DISCOUNT|KORTING|INDIRIM)\\b")
    private val creditLabel = Regex("\\b(CREDIT\\s+NOTE|CREDITNOTA|AVOIR|IADE\\s+FISI|REFUND\\s+RECEIPT|RETOURBON)\\b")
    private val taxWord = Regex("\\b(BTW|TVA|VAT|KDV|TAX)\\b")
    private val taxIncluded = Regex("\\b(INCL\\w*|INBEGREPEN|TTC|DAHIL)\\b")
    private val topTotal = Regex("\\b(GRAND\\s+TOTAL|GENEL\\s+TOPLAM|TOPLAM\\s+TUTAR|ODENECEK(?:\\s+TUTAR)?|TE\\s+BETALEN|NET\\s+A\\s+PAYER|A\\s+PAYER|AMOUNT\\s+DUE|TOTAL\\s+DUE|BALANCE\\s+DUE)\\b")
    private val grossTotal = Regex("\\b(TOTAL\\s+TTC|MONTANT\\s+TOTAL|TOTAALBEDRAG|TOTAAL\\s+INCL\\w*)\\b")
    private val basicTotal = Regex("\\b(TOTAL|TOTAAL|TOPLAM)\\b")
    private val dateExclusion = Regex("\\b(EXPIR\\w*|VALID\\w*|VERVAL\\w*|GELDIG\\w*|DUE\\s+DATE|SON\\s+KULLAN\\w*|GECERLI\\w*)\\b")
    private val dateLabel = Regex("\\b(DATE|DATUM|TARIH|TARIHI|FACTUURDATUM)\\b")
    private val europeanHint = Regex("\\b(DATUM|TARIH|TARIHI|BTW|KDV|TVA|TTC|TOTAAL|TOPLAM|TE\\s+BETALEN|A\\s+PAYER)\\b")
    private val isoDate = Regex("(?<!\\d)(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?!\\d)")
    private val dayFirstDate = Regex("(?<!\\d)(\\d{1,2})([./-])(\\d{1,2})\\2(\\d{4}|\\d{2})(?!\\d)")
    private val namedDate = Regex("(?<!\\d)(\\d{1,2})\\s+([A-Z]+)\\.?\\s+(\\d{4}|\\d{2})(?!\\d)")
    private val monthFirstDate = Regex("\\b([A-Z]+)\\.?\\s+(\\d{1,2}),?\\s+(\\d{4}|\\d{2})(?!\\d)")
    private val months = buildMap<String, Int> {
        listOf(
            "JAN JANUARY JANUARI JANVIER OCAK", "FEB FEBRUARY FEBRUARI FEV FEVRIER SUBAT",
            "MAR MARCH MRT MAART MARS MART", "APR APRIL AVR AVRIL NISAN", "MAY MEI MAI MAYIS",
            "JUN JUNE JUNI JUIN HAZIRAN", "JUL JULY JULI JUIL JUILLET TEMMUZ", "AUG AUGUST AUGUSTUS AOUT AGUSTOS",
            "SEP SEPT SEPTEMBER SEPTEMBRE EYLUL", "OCT OCTOBER OKT OKTOBER OCTOBRE EKIM",
            "NOV NOVEMBER NOVEMBRE KASIM", "DEC DECEMBER DECEMBRE ARALIK"
        ).forEachIndexed { index, words -> words.split(' ').forEach { put(it, index + 1) } }
    }
    private data class AmountCandidate(val cents: Long, val priority: Int)
    private data class DateCandidate(val date: LocalDate, val priority: Int, val ambiguous: Boolean)

    fun parse(text: String): ReceiptFields {
        val raw = text.take(MAX_TEXT_LENGTH)
        val lines = normalize(raw).lines().map { it.trim() }.filter { it.isNotBlank() }
        // Monetary OCR cleanup is deliberately separate: date text and its parsing stay unchanged.
        val amountLines = lines.map(::normalizeAmountLine)
        val currencies = currencyToken.findAll(amountLines.joinToString("\n")).map { match ->
            when (match.value) { "€" -> "EUR"; "$" -> "USD"; "£" -> "GBP"; "₺", "TL" -> "TRY"; else -> match.value }
        }.distinct().toList()
        val currency = when (currencies.size) { 0 -> null; 1 -> currencies.single(); else -> "MIXED" }
        val totals = mutableListOf<AmountCandidate>()
        var creditOrRefund = amountLines.any { creditLabel.containsMatchIn(it) }
        amountLines.forEachIndexed { index, line ->
            val priority = totalPriority(line)
            if (priority > 0) {
                if (negativeAmountPresent(line)) creditOrRefund = true
                var values = amounts(line)
                // Some thermal receipts put the total label and value on separate lines.
                if (values.isEmpty()) {
                    var next = amountLines.getOrNull(index + 1).orEmpty()
                    val separateEuroLine = isEuroOnly(next)
                    if (separateEuroLine) next = amountLines.getOrNull(index + 2).orEmpty()
                    if (isOnlyMoney(next)) {
                        if (negativeAmountPresent(next)) creditOrRefund = true
                        // Only one currency-only line may intervene. Explicit EUR also makes
                        // an integer amount safe here, without guessing arbitrary receipt numbers.
                        values = amounts(if (separateEuroLine) "EUR $next" else next)
                    }
                }
                totals.addAll(values.map { AmountCandidate(it, priority) })
            }
        }
        var fallback = false
        if (totals.isEmpty() && !creditOrRefund) {
            val standalone = amountLines.filterIndexed { index, line ->
                var previous = amountLines.getOrNull(index - 1).orEmpty()
                if (isEuroOnly(previous)) previous = amountLines.getOrNull(index - 2).orEmpty()
                val previousLabelExcluded = amounts(previous).isEmpty() && (totalPriority(previous) < 0 || taxWord.containsMatchIn(previous))
                totalPriority(line) >= 0 && !taxWord.containsMatchIn(line) && currencyToken.containsMatchIn(line) && !previousLabelExcluded
            }.flatMap(::amounts).distinct()
            if (standalone.size == 1) { totals.add(AmountCandidate(standalone.single(), 0)); fallback = true }
        }
        val amountPriority = totals.maxOfOrNull { it.priority }
        val amounts = totals.filter { it.priority == amountPriority }.map { it.cents }.distinct()
        val amountAmbiguous = amounts.size > 1
        val amount = amounts.singleOrNull()?.takeIf { !creditOrRefund && (currency == null || currency == "EUR") }?.let { it / 100.0 }

        val dateCandidates = mutableListOf<DateCandidate>()
        val preferEuropeanOrder = europeanHint.containsMatchIn(lines.joinToString("\n"))
        for (line in lines) {
            if (dateExclusion.containsMatchIn(line)) continue
            val priority = if (dateLabel.containsMatchIn(line)) 1 else 0
            isoDate.findAll(line).forEach { match ->
                date(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt())
                    ?.let { dateCandidates.add(DateCandidate(it, priority, false)) }
            }
            dayFirstDate.findAll(line).forEach { match ->
                val day = match.groupValues[1].toInt(); val month = match.groupValues[3].toInt()
                val ambiguous = match.groupValues[2] != "." && !preferEuropeanOrder && day in 1..12 && month in 1..12 && day != month
                date(year(match.groupValues[4]), month, day)?.let { dateCandidates.add(DateCandidate(it, priority, ambiguous)) }
            }
            namedDate.findAll(line).forEach { match ->
                months[match.groupValues[2]]?.let { month -> date(year(match.groupValues[3]), month, match.groupValues[1].toInt()) }
                    ?.let { dateCandidates.add(DateCandidate(it, priority, false)) }
            }
            monthFirstDate.findAll(line).forEach { match ->
                months[match.groupValues[1]]?.let { month -> date(year(match.groupValues[3]), month, match.groupValues[2].toInt()) }
                    ?.let { dateCandidates.add(DateCandidate(it, priority, false)) }
            }
        }
        val datePriority = dateCandidates.maxOfOrNull { it.priority }
        val bestDates = dateCandidates.filter { it.priority == datePriority }
        val dates = bestDates.map { it.date }.distinct()
        val dateAmbiguous = dates.size > 1 || bestDates.any { it.ambiguous }
        return ReceiptFields(amount, dates.singleOrNull()?.takeUnless { dateAmbiguous }, raw, amountAmbiguous, dateAmbiguous, currency, fallback, creditOrRefund)
    }

    /** User-facing date entry is explicitly day/month/year; stored values use ISO dates. */
    fun parseDateInput(value: String): LocalDate? {
        val text = value.trim()
        Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").matchEntire(text)?.let {
            return date(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
        }
        Regex("^(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})$").matchEntire(text)?.let {
            return date(it.groupValues[3].toInt(), it.groupValues[2].toInt(), it.groupValues[1].toInt())
        }
        return null
    }

    private fun normalize(value: String): String = Normalizer.normalize(value.replace('ı', 'i'), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").uppercase(Locale.ROOT)
    private fun normalizeAmountLine(line: String): String {
        val separatedCurrency = attachedCurrency.replace(line) { "${it.groupValues[1]} " }
        return spacedDecimal.replace(separatedCurrency) { "${it.groupValues[1]}${it.groupValues[2]}${it.groupValues[3]}" }
    }
    private fun isEuroOnly(line: String): Boolean = line == "EUR" || line == "€"
    private fun isPlainBedragTotal(line: String): Boolean {
        val value = bedragLine.matchEntire(line)?.groupValues?.get(1)?.trim() ?: return false
        return value.isBlank() || isOnlyMoney(value)
    }
    private fun year(value: String): Int = value.toInt().let { if (value.length == 2) 2000 + it else it }
    private fun date(year: Int, month: Int, day: Int): LocalDate? =
        if (year !in 1900..2099) null else runCatching { LocalDate.of(year, month, day) }.getOrNull()
    private fun totalPriority(line: String): Int {
        if (amountExclusion.containsMatchIn(line)) return -1
        if (taxWord.containsMatchIn(line) && !taxIncluded.containsMatchIn(line)) return -1
        return when { topTotal.containsMatchIn(line) -> 3; grossTotal.containsMatchIn(line) -> 2; basicTotal.containsMatchIn(line) || isPlainBedragTotal(line) -> 1; else -> 0 }
    }
    private fun amounts(line: String): List<Long> = moneyToken.findAll(line).mapNotNull { match ->
        if (line.substring(match.range.last + 1).trimStart().startsWith('%') || isNegativeMatch(line, match)) null
        else moneyCents(match.value)
    }.toList().ifEmpty {
        // Integer totals are safe only with an explicit currency, not an arbitrary receipt number.
        val integer = Regex("(?:EUR|€)\\s*([0-9]+)(?![0-9.,])|(?<![0-9.,])([0-9]+)\\s*(?:EUR|€)\\b")
        integer.findAll(line).mapNotNull { match ->
            val digits = match.groupValues[1].ifBlank { match.groupValues[2] }
            if (isNegativeMatch(line, match)) null
            else runCatching { BigDecimal(digits).movePointRight(2).longValueExact() }.getOrNull()
        }.toList()
    }
    private fun negativeAmountPresent(line: String): Boolean {
        // Currency between the number and a minus/parenthesis does not turn a credit into a charge.
        val withoutCurrency = currencyToken.replace(line, " ")
        return moneyToken.findAll(line).any { isNegativeMatch(line, it) } ||
            Regex("(?:^|\\s|:)[-−]\\s*\\d+(?:[.,]\\d{2})?(?![\\d.,])").containsMatchIn(withoutCurrency) ||
            Regex("(?<![\\d./-])\\d+(?:[.,]\\d{2})?\\s*[-−](?!\\d)").containsMatchIn(withoutCurrency) ||
            Regex("\\(\\s*\\d+(?:[.,]\\d{2})?\\s*\\)").containsMatchIn(withoutCurrency)
    }
    private fun isNegativeMatch(line: String, match: MatchResult): Boolean {
        val before = currencyToken.replace(line.substring(0, match.range.first), "").trimEnd()
        val after = currencyToken.replace(line.substring(match.range.last + 1), "").trimStart()
        return match.value.startsWith('-') || match.value.startsWith('−') ||
            before.endsWith('-') || before.endsWith('−') ||
            (before.endsWith('(') && after.startsWith(')')) || after.startsWith('-') || after.startsWith('−')
    }
    private fun moneyCents(token: String): Long? {
        val cleaned = token.replace(Regex("[ '\u00A0’]"), "").replace('−', '-')
        if (cleaned.startsWith('-')) return null // A refund is not a positive expense.
        val decimalAt = cleaned.length - 3
        if (decimalAt < 1) return null
        val whole = cleaned.substring(0, decimalAt).replace(",", "").replace(".", "")
        return runCatching { BigDecimal(whole + "." + cleaned.substring(decimalAt + 1)).movePointRight(2).longValueExact() }
            .getOrNull()?.takeIf { it >= 0 }
    }
    private fun isOnlyMoney(line: String): Boolean {
        if (line.isBlank()) return false
        val withoutCurrency = currencyToken.replace(line, "").replace(":", "").trim()
            .removePrefix("(").removeSuffix(")").removeSuffix("-").removeSuffix("−").trim()
            .replace(Regex("^[-−]\\s+"), "-")
        return moneyToken.matchEntire(withoutCurrency) != null || withoutCurrency.matches(Regex("\\d+"))
    }
}

internal fun receiptDateMismatchMessage(receiptDate: LocalDate?, workDate: LocalDate?): String? {
    if (receiptDate == null || workDate == null || receiptDate == workDate) return null
    val format = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    val differentWeek = receiptDate.get(IsoFields.WEEK_BASED_YEAR) != workDate.get(IsoFields.WEEK_BASED_YEAR) ||
        receiptDate.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) != workDate.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
    return (if (differentWeek) "Fiş seçili haftanın dışında. " else "Fiş tarihi seçili günden farklı. ") +
        "Fiş: ${receiptDate.format(format)} · çalışma günü: ${workDate.format(format)}. Giderin çalışma günü değişmez; fiş tarihi ayrıca saklanır."
}
