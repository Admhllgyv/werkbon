package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale

private fun invoiceDate(invoice: SentInvoice): LocalDate? {
    val value = invoice.date.substringBefore(' ')
    return runCatching { LocalDate.parse(value, DateTimeFormatter.ofPattern("dd/MM/yyyy")) }.getOrNull()
        ?: runCatching { LocalDate.parse(value.take(10)) }.getOrNull()
}

@Composable
fun OzetScreen(state: AppState, title: String) {
    val ctx = LocalContext.current
    var monthly by rememberSaveable { mutableStateOf(false) }
    var month by rememberSaveable(stateSaver = ReportMonthSaver) { mutableStateOf(YearMonth.from(mondayOf(WeekNav.year, WeekNav.week))) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    var details by rememberSaveable { mutableStateOf(false) }
    var workerFilter by rememberSaveable { mutableStateOf("") }
    var selectedMonthWeek by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val workRevision by WeekStore.changes.collectAsState()
    val allWork = remember(workRevision) { reportWork(WeekStore.load(ctx)) }
    val allExpenses = remember { reportExpenses(ExpenseStore.load(ctx)) }
    val monday = mondayOf(year, week)
    val periodWork = if (monthly) allWork.filter { YearMonth.from(it.date) == month } else allWork.filter { it.year == year && it.week == week }
    val workers = (state.workers.map { it.name } + allWork.map { it.entry.worker }).distinct().sorted()
    val work = if (workerFilter.isBlank()) periodWork else periodWork.filter { it.entry.worker == workerFilter }
    val expenses = if (monthly) allExpenses.filter { YearMonth.from(it.date) == month } else allExpenses.filter { it.date >= monday && it.date < monday.plusWeeks(1) }
    val invoiceCount = state.visibleInvoices.count { invoice -> invoiceDate(invoice)?.let { date -> if (monthly) YearMonth.from(date) == month else date >= monday && date < monday.plusWeeks(1) } ?: false }
    val missing = reportMissing(state, work)
    val chartMondays = generateSequence(month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())) { it.plusWeeks(1) }
        .takeWhile { it <= month.atEndOfMonth() }.filter { it.plusDays(6) >= month.atDay(1) }.toList()
    val dailyLabels = listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz").take(if (work.any { it.entry.day == 6 }) 7 else 6)
    val chartLabels = if (monthly) chartMondays.map { "H${it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}" } else dailyLabels
    val chartValues = if (monthly) chartMondays.map { start -> work.filter { it.date >= start && it.date < start.plusWeeks(1) }.sumOf { it.entry.hours() } }
        else dailyLabels.indices.map { day -> work.filter { it.entry.day == day }.sumOf { it.entry.hours() } }
    val dateFormat = DateTimeFormatter.ofPattern("dd MMM", Locale("tr", "TR"))

    AdmScreen {
        if (monthly) ReportMonthPicker(month) { month = it }
        else AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
        AdmPeriodModeSwitch(monthly, { monthly = false }, {
            if (!monthly) month = YearMonth.from(mondayOf(year, week))
            monthly = true
        })
        Picker("Çalışan", workerFilter.ifBlank { "Tümü" }, listOf("Tümü") + workers.filter { it != "Tümü" }, { workerFilter = if (it == "Tümü") "" else it })
        if (workerFilter.isNotBlank()) Text("Saatler ve iş tutarı seçili çalışana; fatura ve gider toplamları tüm ekibe aittir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmStat("Toplam çalışma", "${hoursText(work.sumOf { it.entry.hours() })} sa", Icons.Default.Schedule, Modifier.weight(1f).fillMaxHeight())
            AdmStat(if (missing.isEmpty()) "Tahmini iş tutarı" else "Kısmi iş tutarı", money(reportAmount(state, work)), Icons.Default.Payments, Modifier.weight(1f).fillMaxHeight())
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmStat("Proje sayısı", work.map { it.entry.project }.distinct().size.toString(), Icons.Default.FolderOpen, Modifier.weight(1f).fillMaxHeight())
            AdmStat("Fatura sayısı", invoiceCount.toString(), Icons.Default.ReceiptLong, Modifier.weight(1f).fillMaxHeight())
        }
        if (missing.isNotEmpty()) Text("${missing.size} projede müşteri/ücret eşleşmesi eksik; tutara dahil edilmedi.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        AdmCard {
            AdmSection(if (monthly) "Haftalık çalışma · ${reportMonths[month.monthValue - 1]}" else "Günlük çalışma", Icons.Default.BarChart)
            AdmBarChart(chartLabels, chartValues)
        }
        if (monthly) {
            AdmSection("Aylık hafta dökümü", Icons.Default.CalendarMonth)
            AdmCard(padding = 0.dp) {
                chartMondays.forEachIndexed { index, start ->
                    val period = start.get(IsoFields.WEEK_BASED_YEAR) to start.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
                    val rows = work.filter { it.year == period.first && it.week == period.second }
                    if (index > 0) AdmDivider()
                    AdmListRow("Hafta ${period.second}",
                        "${maxOf(start, month.atDay(1)).format(dateFormat)} – ${minOf(start.plusDays(6), month.atEndOfMonth()).format(dateFormat)}",
                        Icons.Default.CalendarToday, trailing = {
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${hoursText(rows.sumOf { it.entry.hours() })} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Text(money(reportAmount(state, rows)), style = MaterialTheme.typography.labelMedium)
                            }
                        }, onClick = { selectedMonthWeek = period })
                }
            }
        }
        if (work.isEmpty() && expenses.isEmpty()) AdmEmpty("Bu dönemde kayıt yok", "Önceki veya sonraki döneme geçebilir ya da Werkbon’dan çalışma ekleyebilirsiniz.", Icons.Default.EventNote)
        else {
            AdmAction("Çalışma kayıtlarını göster", { details = true }, icon = Icons.Default.FormatListBulleted, primary = false, enabled = work.isNotEmpty())
            if (work.isNotEmpty()) {
                WorkerEarningsSummary(state, work.map { it.entry }, if (monthly) "Çalışanların aylık ücretleri" else "Çalışanların haftalık ücretleri")
                ReportTotalsList("Proje bazında çalışma", work.groupBy { it.entry.project }.mapValues { it.value.sumOf { row -> row.entry.hours() } }, Icons.Default.FolderOpen)
            }
            AdmSection("Fiş ve giderler", Icons.Default.ReceiptLong)
            AdmStat("Toplam gider", money(expenses.sumOf { it.expense.amount }), Icons.Default.ReceiptLong)
            if (expenses.isEmpty()) Text("Bu döneme ait gider kaydı yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else AdmCard(padding = 0.dp) {
                expenses.sortedBy { it.date }.forEachIndexed { index, row ->
                    AdmListRow(row.expense.category, "${row.date.format(dateFormat)} · ${row.expense.project}", Icons.Default.ReceiptLong,
                        trailing = {
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(money(row.expense.amount), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                if (row.expense.image.isNotBlank()) Thumb(File(receiptsDir(ctx), row.expense.image))
                            }
                        })
                    if (index < expenses.lastIndex) AdmDivider()
                }
            }
        }
        Text("İş tutarı çalışma saatleri üzerinden hesaplanır; KDV ve giderler dahil değildir. Fatura sayısı, bu uygulamada kayıtlı faturaların düzenlenme tarihine göredir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    selectedMonthWeek?.let { period ->
        AdmSheet("${period.first} · Hafta ${period.second}", { selectedMonthWeek = null }, "${reportMonths[month.monthValue - 1]} ${month.year} · seçili ayın kayıtları") {
            val rows = work.filter { it.year == period.first && it.week == period.second }
            if (rows.isEmpty()) AdmEmpty("Çalışma kaydı yok", "Bu hafta ve filtre için saat kaydedilmemiş.", Icons.Default.EventNote)
            else GroupedWorkDays(rows)
        }
    }
    if (details) AdmSheet("Çalışma kayıtları", { details = false }, if (monthly) "${reportMonths[month.monthValue - 1]} ${month.year}" else "$year · Hafta $week") {
        val groupedWeeks = work.groupBy { it.year to it.week }.entries.sortedBy { mondayOf(it.key.first, it.key.second) }
        groupedWeeks.forEach { (period, weekRows) ->
            if (monthly) {
                AdmSection("${period.first} · Hafta ${period.second}", Icons.Default.DateRange)
                Text("Hafta toplamı · ${hoursText(weekRows.sumOf { it.entry.hours() })} saat", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            GroupedWorkDays(weekRows)
        }
    }
}

internal data class WorkerCostLine(val name: String, val hours: Double, val rate: Double?, val amount: Double?)
internal data class WorkforceCosts(val total: Double, val lines: List<WorkerCostLine>, val missingWorkers: List<String>)

internal fun workforceCosts(state: AppState, entries: List<WorkEntry>): WorkforceCosts {
    val lines = entries.groupBy { it.worker }.map { (name, rows) ->
        val hours = r2(rows.sumOf { it.hours() })
        val rate = state.workers.singleOrNull { it.name.trim().equals(name.trim(), true) }?.rate?.takeIf { it.isFinite() && it >= 0.0 }
        WorkerCostLine(name, hours, rate, rate?.let { r2(hours * it) })
    }
    return WorkforceCosts(r2(lines.sumOf { it.amount ?: 0.0 }), lines, lines.filter { it.rate == null }.map { it.name })
}

@Composable
private fun WorkerEarningsSummary(state: AppState, entries: List<WorkEntry>, heading: String) {
    val costs = workforceCosts(state, entries)
    AdmSection(heading, Icons.Default.Groups)
    AdmCard(padding = 0.dp) {
        costs.lines.forEachIndexed { index, worker ->
            AdmListRow(worker.name, "${hoursText(worker.hours)} sa · ${worker.rate?.let { money(it) + " / saat" } ?: "Çalışan ücreti bulunamadı"}", Icons.Default.PersonOutline,
                trailing = { Text(worker.amount?.let(::money) ?: "—", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
            if (index < costs.lines.lastIndex) AdmDivider()
        }
    }
    AdmStat(if (costs.missingWorkers.isEmpty()) "Toplam çalışan ücreti" else "Bilinen çalışan ücretleri", money(costs.total), Icons.Default.Payments)
    Text("Çalışanların ücretleri, Ekip sekmesindeki güncel saatlik ücretlerinden hesaplanır; firmanın müşteriye kestiği işçilik tutarından ayrıdır.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (costs.missingWorkers.isNotEmpty()) Text("Ücreti bulunmayan çalışanlar: ${costs.missingWorkers.joinToString()}. Toplama dahil edilmediler.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun GroupedWorkDays(rows: List<ReportWork>) {
    val dateFormat = DateTimeFormatter.ofPattern("dd MMMM yyyy · EEEE", Locale("tr", "TR"))
    rows.groupBy { it.date }.toSortedMap().forEach { (date, dayRows) ->
        AdmCard(padding = 0.dp) {
            AdmListRow(date.format(dateFormat), "Gün toplamı", Icons.Default.CalendarToday,
                trailing = { Text("${hoursText(dayRows.sumOf { it.entry.hours() })} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
            AdmDivider()
            dayRows.sortedWith(compareBy<ReportWork> { it.entry.project }.thenBy { it.entry.worker }).forEachIndexed { index, row ->
                AdmListRow(row.entry.worker, "${row.entry.project}\n${hm(row.entry.start)} – ${hm(row.entry.end)} · Mola ${hm(row.entry.pause)}", Icons.Default.PersonOutline,
                    trailing = { Text("${hoursText(row.entry.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
                if (index < dayRows.lastIndex) AdmDivider()
            }
        }
    }
}
