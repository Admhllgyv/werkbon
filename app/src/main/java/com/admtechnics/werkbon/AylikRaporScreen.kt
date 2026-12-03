package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale

internal val ReportMonthSaver = Saver<YearMonth, String>(save = { it.toString() }, restore = { runCatching { YearMonth.parse(it) }.getOrNull() })
internal val reportMonths = listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
internal data class ReportWork(val date: LocalDate, val year: Int, val week: Int, val entry: WorkEntry)
internal data class ReportExpense(val date: LocalDate, val expense: Expense)
internal fun reportWork(weeks: Map<String, List<WorkEntry>>): List<ReportWork> = weeks.flatMap { (key, rows) ->
    runCatching {
        val year = key.substringBefore("-W").toInt(); val week = key.substringAfter("-W").toInt(); val monday = mondayOf(year, week)
        rows.map { ReportWork(monday.plusDays(it.day.toLong()), year, week, it) }
    }.getOrDefault(emptyList())
}
internal fun reportExpenses(weeks: Map<String, List<Expense>>): List<ReportExpense> = weeks.flatMap { (key, rows) ->
    runCatching {
        val monday = mondayOf(key.substringBefore("-W").toInt(), key.substringAfter("-W").toInt())
        rows.map { ReportExpense(monday.plusDays(it.day.toLong()), it) }
    }.getOrDefault(emptyList())
}
internal fun reportAmount(state: AppState, work: List<ReportWork>): Double = r2(work.groupBy { it.year }.values.sumOf { rows -> estimateWork(state, rows.map { it.entry }, rows.first().year).amount })
internal fun reportMissing(state: AppState, work: List<ReportWork>): List<String> = work.groupBy { it.year }.values.flatMap { rows -> estimateWork(state, rows.map { it.entry }, rows.first().year).missingLabels }.distinct()

@Composable
internal fun ReportMonthPicker(month: YearMonth, onChange: (YearMonth) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    AdmPeriod("${reportMonths[month.monthValue - 1]} ${month.year}", onPrevious = { onChange(month.minusMonths(1)) }, onNext = { onChange(month.plusMonths(1)) }, onChoose = { open = true })
    if (open) {
        var year by rememberSaveable { mutableStateOf(month.year) }
        var number by rememberSaveable { mutableStateOf(month.monthValue) }
        AdmSheet("Ay seçin", { open = false }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Picker("Yıl", year.toString(), (minOf(2020, year)..maxOf(LocalDate.now().year + 5, year)).map { it.toString() }, { year = it.toInt() }, Modifier.weight(1f))
                Picker("Ay", reportMonths[number - 1], reportMonths, { number = reportMonths.indexOf(it) + 1 }, Modifier.weight(1f))
            }
            AdmAction("Göster", { onChange(YearMonth.of(year, number)); open = false }, icon = Icons.Default.Check)
        }
    }
}

@Composable
internal fun ReportTotalsList(title: String, rows: Map<String, Double>, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    AdmSection(title, icon)
    AdmCard(padding = 0.dp) {
        rows.entries.forEachIndexed { index, entry ->
            AdmListRow(entry.key, icon = icon, trailing = { Text("${hoursText(entry.value)} sa", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) })
            if (index < rows.size - 1) AdmDivider()
        }
    }
}

@Composable
private fun MonthlyTotalBand(hours: Double, amount: Double, partial: Boolean) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .55f)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Functions, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text("Aylık toplam", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${hoursText(hours)} sa", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.weight(1.2f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Payments, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(if (partial) "Kısmi iş tutarı" else "Tahmini iş tutarı", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(money(amount), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
fun AylikRaporScreen(state: AppState, title: String) {
    val ctx = LocalContext.current
    var month by rememberSaveable(stateSaver = ReportMonthSaver) { mutableStateOf(YearMonth.from(mondayOf(WeekNav.year, WeekNav.week))) }
    var workerFilter by rememberSaveable { mutableStateOf("Tümü") }
    var selectedWeek by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val allWork = remember { reportWork(WeekStore.load(ctx)) }
    val allExpenses = remember { reportExpenses(ExpenseStore.load(ctx)) }
    val work = allWork.filter { YearMonth.from(it.date) == month && (workerFilter == "Tümü" || it.entry.worker == workerFilter) }
    val expenses = allExpenses.filter { YearMonth.from(it.date) == month }
    val workers = (listOf("Tümü") + state.workers.map { it.name } + allWork.map { it.entry.worker }).distinct()
    val totalHours = r2(work.sumOf { it.entry.hours() })
    val totalAmount = reportAmount(state, work)
    val missing = reportMissing(state, work)
    val dateFormat = DateTimeFormatter.ofPattern("dd MMM", Locale("tr", "TR"))
    val weeks = generateSequence(month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())) { it.plusWeeks(1) }.takeWhile { it <= month.atEndOfMonth() }.filter { it.plusDays(4) >= month.atDay(1) }.toList()
    val workerHours = work.groupBy { it.entry.worker }.mapValues { r2(it.value.sumOf { row -> row.entry.hours() }) }

    AdmScreen {
        ReportMonthPicker(month) { month = it; selectedWeek = null }
        Picker("Çalışan", workerFilter, workers, { workerFilter = it }, Modifier.fillMaxWidth())
        AdmCard(padding = 0.dp) {
            weeks.forEachIndexed { index, monday ->
                val year = monday.get(IsoFields.WEEK_BASED_YEAR); val week = monday.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
                val rows = work.filter { it.year == year && it.week == week }
                val start = maxOf(monday, month.atDay(1)); val end = minOf(monday.plusDays(4), month.atEndOfMonth())
                val label = if (start > end) "Bu ayda iş günü yok" else "${start.format(dateFormat)} – ${end.format(dateFormat)}"
                AdmListRow("Hafta $week", label, Icons.Default.CalendarToday,
                    trailing = {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${hoursText(rows.sumOf { it.entry.hours() })} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text(money(reportAmount(state, rows)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }, onClick = { selectedWeek = year to week })
                if (index < weeks.lastIndex) AdmDivider()
            }
        }
        MonthlyTotalBand(totalHours, totalAmount, missing.isNotEmpty())
        if (missing.isNotEmpty()) Text("${missing.size} projede müşteri/ücret eşleşmesi eksik. İş tutarı yalnızca eşleşen kayıtlardan hesaplandı.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        Text("İş tutarı çalışma saatleri üzerinden hesaplanır; KDV ve giderler dahil değildir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (work.isEmpty()) AdmEmpty("Bu dönem için çalışma yok", "Başka bir ay veya çalışan seçebilirsiniz.", Icons.Default.EventNote)
        else {
            AdmSection("Çalışan ücretleri", Icons.Default.Groups)
            AdmCard(padding = 0.dp) {
                workerHours.entries.forEachIndexed { index, item ->
                    val rate = state.workers.find { it.name == item.key }?.rate
                    AdmListRow(item.key, "${hoursText(item.value)} sa · ${rate?.let { money(it) + " / saat" } ?: "Saatlik ücret bulunamadı"}", Icons.Default.PersonOutline,
                        trailing = { Text(rate?.let { money(r2(item.value * it)) } ?: "—", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
                    if (index < workerHours.size - 1) AdmDivider()
                }
            }
            AdmStat("Toplam çalışan ücreti", money(workerHours.entries.sumOf { (name, hours) -> r2(hours * (state.workers.find { it.name == name }?.rate ?: 0.0)) }), Icons.Default.Payments)
            Text("Ücretler Ayarlar’daki güncel çalışan ücretleriyle hesaplanır.${if (workerHours.keys.any { name -> state.workers.none { it.name == name } }) " Ücreti bulunmayan çalışanlar toplama dahil edilmedi." else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AdmStat("Fiş ve gider toplamı", money(expenses.sumOf { it.expense.amount }), Icons.Default.ReceiptLong)
        if (workerFilter != "Tümü") Text("Gider toplamı tüm çalışanları kapsar.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (work.isNotEmpty()) ReportTotalsList("Proje bazında çalışma", work.groupBy { it.entry.project }.mapValues { it.value.sumOf { row -> row.entry.hours() } }, Icons.Default.FolderOpen)
    }
    selectedWeek?.let { (year, week) ->
        val rows = work.filter { it.year == year && it.week == week }.sortedBy { it.date }
        AdmSheet("Hafta $week", { selectedWeek = null }, "${reportMonths[month.monthValue - 1]} ${month.year} · seçili ayın kayıtları") {
            if (rows.isEmpty()) AdmEmpty("Çalışma kaydı yok", "Bu hafta ve filtre için saat kaydedilmemiş.", Icons.Default.EventNote)
            rows.forEach { row ->
                AdmListRow(row.entry.worker, "${row.date.format(dateFormat)} · ${row.entry.project}", Icons.Default.PersonOutline,
                    trailing = { Text("${hoursText(row.entry.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
                AdmDivider()
            }
        }
    }
}
