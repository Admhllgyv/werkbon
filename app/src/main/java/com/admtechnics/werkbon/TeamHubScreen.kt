package com.admtechnics.werkbon

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.YearMonth

/** Local payroll estimates are always based on locally stored hours, not unapproved remote entries. */
@Composable
internal fun TeamHubScreen(state: AppState, onChange: (AppState) -> Unit) {
    val ctx = LocalContext.current
    var section by rememberSaveable { mutableStateOf(-1) }
    var monthly by rememberSaveable { mutableStateOf(false) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    var month by rememberSaveable(stateSaver = ReportMonthSaver) { mutableStateOf(YearMonth.from(mondayOf(year, week))) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = section != -1) { section = -1 }

    AdmScreen {
        if (section >= 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { section = -1 }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Ekip ana sayfası", tint = MaterialTheme.colorScheme.primary)
                }
                Text(when(section) {
                    0 -> "Onaylar ve kayıtlar"
                    3 -> "İzin talepleri"
                    5 -> "Ekip takvimi"
                    6 -> "WhatsApp sekreteri"
                    else -> "Hesaplar ve bağlantı"
                }, style = MaterialTheme.typography.titleMedium)
            }
            when (section) {
                5 -> TeamCalendarPanel(state)
                6 -> TeamWhatsAppPanel()
                else -> TeamSettings(state, initialPage = section)
            }
        } else {
            // Leaving the server pane disposes this snapshot; reopening shows newly imported work.
            val allWork = remember(state) { reportWork(WeekStore.load(ctx)) }
            val work = if (monthly) allWork.filter { YearMonth.from(it.date) == month }
                else allWork.filter { it.year == year && it.week == week }
            val costs = workforceCosts(state, work.map { it.entry })
            val missing = reportMissing(state, work)
            if (monthly) ReportMonthPicker(month) { month = it }
            else AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdmAction("Haftalık", { monthly = false }, Modifier.weight(1f), Icons.Default.DateRange, primary = !monthly)
                AdmAction("Aylık", { if (!monthly) month = YearMonth.from(mondayOf(year, week)); monthly = true }, Modifier.weight(1f), Icons.Default.CalendarMonth, primary = monthly)
            }
            AdmSummaryBand(expandToContent = true) {
                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Ekip durumu", color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TeamBandMetric("Kayıtlı çalışan", "${state.workers.size} kişi", Modifier.weight(1f))
                        TeamBandMetric("Kayıtlı çalışma", "${hoursText(work.sumOf { it.entry.hours() })} sa", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TeamBandMetric(if (costs.missingWorkers.isEmpty()) "Çalışan ücreti" else "Bilinen ücret", money(costs.total), Modifier.weight(1f))
                        TeamBandMetric(if (missing.isEmpty()) "Tahmini iş tutarı" else "Kısmi iş tutarı", money(reportAmount(state, work)), Modifier.weight(1f))
                    }
                }
            }
            Text("Telefonunuzdaki kayıtlı saatler ve güncel ücretlerle hesaplanır; henüz onaylanmamış saatler dahil değildir. İş tutarı KDV ve gider hariçtir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (costs.missingWorkers.isNotEmpty() || missing.isNotEmpty()) Text("Eksik ücret veya proje eşleşmesi var. Gösterilen toplamlar kısmi olabilir.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            AdmSection("Ekip yönetimi", Icons.Default.Groups)
            AdmCard(padding = 0.dp) {
                AdmListRow("Onaylar ve kayıtlar", "Gelen saatler, masraf fişleri ve eksik kayıtlar", Icons.Default.Assignment, onClick = { section = 0 })
                AdmDivider()
                AdmListRow("İzin talepleri", "Çalışanların izin başvuruları ve yönetici onayı", Icons.Default.CalendarMonth, onClick = { section = 3 })
                AdmDivider()
                AdmListRow("Ekip takvimi", "Çalışma günleri, izinler ve BE / NL tatilleri", Icons.Default.DateRange, onClick = { section = 5 })
                AdmDivider()
                AdmListRow("WhatsApp sekreteri", "Bağlantı, test çalışanı ve mesaj durumu", Icons.Default.Chat, onClick = { section = 6 })
                AdmDivider()
                AdmListRow("Hesaplar ve senkronizasyon", "Web sitesi, çalışan telefonu ve WhatsApp tercihleri", Icons.Default.Sync, onClick = { section = 4 })
            }
            AdmSection("Çalışanlar", Icons.Default.Groups, "Ekle") { adding = true }
            val names = (state.workers.map { it.name } + work.map { it.entry.worker }).distinct()
            if (names.isEmpty()) AdmEmpty("Henüz çalışan yok", "Ekip listesine çalışan ekleyin.", Icons.Default.Groups)
            else AdmCard(padding = 0.dp) {
                names.forEachIndexed { index, name ->
                    val rows = work.filter { it.entry.worker == name }
                    val rate = state.workers.singleOrNull { it.name == name }?.rate
                    val hours = r2(rows.sumOf { it.entry.hours() })
                    val projectCount = rows.map { it.entry.project }.distinct().size
                    if (index > 0) AdmDivider()
                    AdmListRow(name, "${hoursText(hours)} sa · $projectCount proje · ${rate?.let { money(it) + " / sa" } ?: "Ücret eksik"}", Icons.Default.PersonOutline,
                        trailing = {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(rate?.let { money(r2(it * hours)) } ?: "—", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp))
                            }
                        }, onClick = { selected = name })
                }
            }
            selected?.let { name ->
                val rows = work.filter { it.entry.worker == name }
                val worker = state.workers.singleOrNull { it.name == name }
                val hours = r2(rows.sumOf { it.entry.hours() })
                AdmSheet(name, { selected = null }, if (monthly) "${reportMonths[month.monthValue - 1]} ${month.year}" else "$year · Hafta $week") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AdmStat("Çalışma", "${hoursText(hours)} sa", Icons.Default.Schedule, Modifier.weight(1f))
                        AdmStat("Tahmini ücret", worker?.let { money(r2(hours * it.rate)) } ?: "—", Icons.Default.Payments, Modifier.weight(1f))
                    }
                    if (worker != null) AdmAction("Saatlik ücreti düzenle", { selected = null; editing = name }, icon = Icons.Default.Edit, primary = false)
                    if (rows.isEmpty()) AdmEmpty("Bu dönemde çalışma yok", "Başka bir hafta veya ay seçebilirsiniz.", Icons.Default.EventNote)
                    else {
                        ReportTotalsList("Projeler", rows.groupBy { it.entry.project }.mapValues { it.value.sumOf { row -> row.entry.hours() } }, Icons.Default.FolderOpen)
                        AdmSection("Çalışma günleri", Icons.Default.CalendarToday)
                        GroupedWorkDays(rows)
                    }
                    val first = if (monthly) month.atDay(1) else mondayOf(year, week)
                    val last = if (monthly) month.atEndOfMonth() else first.plusDays(6)
                    TeamWorkerHistory(name, first, last)
                }
            }
        }
    }

    if (adding || editing != null) {
        val original = state.workers.singleOrNull { it.name == editing }
        WorkerEditor(original, state.workers.filter { it.name != original?.name }, { adding = false; editing = null }, { worker ->
            val list = if (original == null) state.workers + worker else state.workers.map { if (it.name == original.name) worker else it }
            onChange(state.copy(workers = list)); adding = false; editing = null
        }, if (original != null && state.workers.size > 1) ({
            deleting = original.name; editing = null; adding = false
        }) else null)
    }
    deleting?.let { name ->
        AdmConfirm("Çalışanı sil", "$name ekip listesinden kaldırılacak. Önceki çalışma kayıtları korunur. Web hesabı ayrı olarak yönetilir.", "Sil", {
            if (state.workers.size > 1) onChange(state.copy(workers = state.workers.filterNot { it.name == name }))
            deleting = null
        }, { deleting = null }, true)
    }
}

@Composable
private fun TeamBandMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .8f), style = MaterialTheme.typography.labelSmall)
        Text(value, color = MaterialTheme.colorScheme.inversePrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
