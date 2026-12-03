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
    var monthly by rememberSaveable { mutableStateOf(true) }
    var month by rememberSaveable(stateSaver = ReportMonthSaver) { mutableStateOf(YearMonth.from(mondayOf(WeekNav.year, WeekNav.week))) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    var details by rememberSaveable { mutableStateOf(false) }
    val allWork = remember { reportWork(WeekStore.load(ctx)) }
    val allExpenses = remember { reportExpenses(ExpenseStore.load(ctx)) }
    val monday = mondayOf(year, week)
    val work = if (monthly) allWork.filter { YearMonth.from(it.date) == month } else allWork.filter { it.year == year && it.week == week }
    val expenses = if (monthly) allExpenses.filter { YearMonth.from(it.date) == month } else allExpenses.filter { it.date >= monday && it.date < monday.plusWeeks(1) }
    val invoiceCount = state.sentInvoices.count { invoice -> invoiceDate(invoice)?.let { date -> if (monthly) YearMonth.from(date) == month else date >= monday && date < monday.plusWeeks(1) } ?: false }
    val missing = reportMissing(state, work)
    val chartMondays = generateSequence(month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())) { it.plusWeeks(1) }
        .takeWhile { it <= month.atEndOfMonth() }.filter { it.plusDays(4) >= month.atDay(1) }.toList()
    val chartLabels = if (monthly) chartMondays.map { "H${it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}" } else listOf("Pzt", "Sal", "Çar", "Per", "Cum")
    val chartValues = if (monthly) chartMondays.map { start -> work.filter { it.date >= start && it.date < start.plusWeeks(1) }.sumOf { it.entry.hours() } }
        else (0..4).map { day -> work.filter { it.entry.day == day }.sumOf { it.entry.hours() } }
    val dateFormat = DateTimeFormatter.ofPattern("dd MMM", Locale("tr", "TR"))

    AdmScreen {
        if (monthly) ReportMonthPicker(month) { month = it }
        else AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Aylık", { monthly = true }, Modifier.weight(1f), Icons.Default.CalendarMonth, primary = monthly)
            AdmAction("Haftalık", { monthly = false }, Modifier.weight(1f), Icons.Default.DateRange, primary = !monthly)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmStat("Toplam çalışma", "${hoursText(work.sumOf { it.entry.hours() })} sa", Icons.Default.Schedule, Modifier.weight(1f))
            AdmStat(if (missing.isEmpty()) "Tahmini iş tutarı" else "Kısmi iş tutarı", money(reportAmount(state, work)), Icons.Default.Payments, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmStat("Proje sayısı", work.map { it.entry.project }.distinct().size.toString(), Icons.Default.FolderOpen, Modifier.weight(1f))
            AdmStat("Fatura sayısı", invoiceCount.toString(), Icons.Default.ReceiptLong, Modifier.weight(1f))
        }
        if (missing.isNotEmpty()) Text("${missing.size} projede müşteri/ücret eşleşmesi eksik; tutara dahil edilmedi.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        AdmCard {
            AdmSection(if (monthly) "Haftalık çalışma · ${reportMonths[month.monthValue - 1]}" else "Günlük çalışma", Icons.Default.BarChart)
            AdmBarChart(chartLabels, chartValues)
        }
        if (work.isEmpty() && expenses.isEmpty()) AdmEmpty("Bu dönemde kayıt yok", "Önceki veya sonraki döneme geçebilir ya da Werkbon’dan çalışma ekleyebilirsiniz.", Icons.Default.EventNote)
        else {
            AdmAction("Çalışma kayıtlarını göster", { details = true }, icon = Icons.Default.FormatListBulleted, primary = false, enabled = work.isNotEmpty())
            if (work.isNotEmpty()) {
                ReportTotalsList("Çalışan bazında çalışma", work.groupBy { it.entry.worker }.mapValues { it.value.sumOf { row -> row.entry.hours() } }, Icons.Default.Groups)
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
    if (details) AdmSheet("Çalışma kayıtları", { details = false }, if (monthly) "${reportMonths[month.monthValue - 1]} ${month.year}" else "$year · Hafta $week") {
        work.sortedWith(compareBy<ReportWork> { it.date }.thenBy { it.entry.project }.thenBy { it.entry.worker }).forEach { row ->
            AdmListRow(row.entry.worker, "${row.date.format(dateFormat)} · ${row.entry.project}\n${hm(row.entry.start)} – ${hm(row.entry.end)} · Mola ${hm(row.entry.pause)}", Icons.Default.PersonOutline,
                trailing = { Text("${hoursText(row.entry.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
            AdmDivider()
        }
    }
}
