package com.admtechnics.werkbon

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DashboardScreen(state: AppState, navigate: (Int) -> Unit) {
    val ctx = LocalContext.current
    val backupStatus by remember(ctx) { BackupManager.observe(ctx) }.collectAsState()
    var year by remember { mutableStateOf(WeekNav.year) }
    var week by remember { mutableStateOf(WeekNav.week) }
    val workRevision by WeekStore.changes.collectAsState()
    val entries = remember(year, week, workRevision) { WeekStore.load(ctx)["$year-W$week"].orEmpty() }
    val estimate = estimateWork(state, entries, year)
    val groups = entries.groupBy { it.project }
    var showMissing by remember { mutableStateOf(false) }
    AdmScreen {
        AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
        AdmSummaryBand {
            Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                DashboardMetric("Toplam çalışma", "${hoursText(estimate.hours)} saat", Icons.Default.Schedule, Modifier.weight(1f), false)
                Box(Modifier.width(1.dp).height(36.dp).background(MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .14f)))
                Spacer(Modifier.width(13.dp))
                DashboardMetric(if (estimate.missingLabels.isEmpty()) "Tahmini iş tutarı" else "Kısmi iş tutarı",
                    if (estimate.missingLabels.size == groups.size && groups.isNotEmpty()) "Hesaplanamadı" else money(estimate.amount),
                    Icons.Default.Payments, Modifier.weight(1f), true)
            }
        }
        if (backupStatus.localError.isNotBlank() || backupStatus.externalError.isNotBlank()) {
            AdmCard(padding = 0.dp) {
                AdmListRow("Yedeklemeyi kontrol edin", "Ayarlar → Yedekleme bölümünde işlem sonucu var", Icons.Default.Backup,
                    trailing = { Icon(Icons.Default.ErrorOutline, "Yedekleme uyarısı", tint = MaterialTheme.colorScheme.error) },
                    onClick = { navigate(6) })
            }
        }
        if (estimate.missingLabels.isNotEmpty()) {
            Surface(onClick = { showMissing = true }, color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(11.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("${estimate.missingLabels.size} proje için müşteri / ücret eşleşmesi gerekiyor", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmStat("Projeler", groups.size.toString(), Icons.Default.FolderOpen, Modifier.weight(1f))
            AdmStat("Çalışanlar", entries.map { it.worker }.distinct().size.toString(), Icons.Default.Groups, Modifier.weight(1f))
        }
        AdmCard {
            AdmSection("Haftalık çalışma dağılımı", Icons.Default.BarChart)
            val dailyLabels = listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz").take(if (entries.any { it.day == 6 }) 7 else 6)
            AdmBarChart(dailyLabels, dailyLabels.indices.map { day -> entries.filter { it.day == day }.sumOf { it.hours() } })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Saat ekle", { navigate(0) }, Modifier.weight(1f), Icons.Default.AddCircleOutline)
            AdmAction("Fatura oluştur", { navigate(5) }, Modifier.weight(1f), Icons.Default.ReceiptLong, primary = false)
        }
        AdmCard(padding = 0.dp) {
            Box(Modifier.padding(horizontal = 10.dp)) {
                AdmSection("Bu haftanın projeleri", Icons.Default.WorkOutline, "Tümü") { navigate(3) }
            }
            if (groups.isEmpty()) {
                AdmEmpty("Bu hafta henüz boş", "Saat ekleyerek haftalık çalışma planınızı oluşturun.", Icons.Default.EventAvailable)
            } else groups.entries.sortedByDescending { it.value.sumOf { entry -> entry.hours() } }.forEachIndexed { index, (label, rows) ->
                if (index > 0) AdmDivider()
                AdmListRow(label, "${rows.map { it.worker }.distinct().size} çalışan", Icons.Default.FolderOpen,
                    trailing = { Text("${hoursText(rows.sumOf { it.hours() })} sa", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) },
                    onClick = { navigate(0) })
            }
        }
        if (state.visibleProformas.isNotEmpty()) {
            AdmCard {
                AdmSection("Proforma takibi", Icons.Default.Description, "Tümü") { navigate(4) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ProformaCount("Bekleyen", state.visibleProformas.count { requiresProforma(state, it) && it.reference.isBlank() && it.invoiceNumber.isBlank() })
                    ProformaCount("Onaylanan", state.visibleProformas.count { requiresProforma(state, it) && it.reference.isNotBlank() && it.invoiceNumber.isBlank() })
                    ProformaCount("Faturalanan", state.visibleProformas.count { it.invoiceNumber.isNotBlank() })
                }
                Text("Tüm dönemlerdeki kayıtlar", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val withoutApproval = state.visibleProformas.count { !requiresProforma(state, it) && it.invoiceNumber.isBlank() }
                if (withoutApproval > 0) Text("$withoutApproval çalışma dökümü için onay gerekmiyor", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Tahmini iş tutarı, kayıtlı saatler ve müşteri ücretleriyle hesaplanır. Gider ve KDV hariçtir.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp))
    }
    if (showMissing) AdmSheet("Tutar neden eksik?", { showMissing = false }) {
        Text("Bu kayıtların proje veya müşteri bağlantısı bulunamadı. Eşleşen çalışmaların tutarı hesaplandı; eksik olanlar toplama katılmadı.",
            style = MaterialTheme.typography.bodyMedium)
        AdmCard(padding = 0.dp) {
            estimate.missingLabels.forEach { AdmListRow(it, "Proje müşteri bağlantısını kontrol edin", Icons.Default.FolderOpen) }
        }
        AdmAction("Projeleri düzenle", { showMissing = false; navigate(3) }, Modifier.fillMaxWidth(), Icons.Default.Edit)
    }
}

@Composable
private fun DashboardMetric(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
                            modifier: Modifier, accent: Boolean) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(23.dp), tint = MaterialTheme.colorScheme.inversePrimary)
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 10.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .8f))
            Text(value, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold,
                color = if (accent) MaterialTheme.colorScheme.inversePrimary else MaterialTheme.colorScheme.inverseOnSurface, maxLines = 2)
        }
    }
}

@Composable
private fun ProformaCount(label: String, count: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(count.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
