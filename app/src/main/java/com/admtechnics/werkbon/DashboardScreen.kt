package com.admtechnics.werkbon

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.temporal.IsoFields
import java.util.Locale

@Composable
fun DashboardScreen(state: AppState, navigate: (Int) -> Unit) {
    val ctx = LocalContext.current
    var year by remember { mutableStateOf(WeekNav.year) }
    var week by remember { mutableStateOf(WeekNav.week) }
    val entries = WeekStore.load(ctx)["$year-W$week"].orEmpty()
    val groups = entries.groupBy { it.project }
    val hours = entries.sumOf { it.hours() }
    fun shift(delta: Long) {
        val day = mondayOf(year, week).plusWeeks(delta)
        year = day.get(IsoFields.WEEK_BASED_YEAR); week = day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        WeekNav.year = year; WeekNav.week = week
    }
    fun rate(label: String): Double? {
        val p = state.projects.singleOrNull { "${it.code} - ${it.name}" == label } ?: return null
        return state.customers.singleOrNull { it.name == p.customerName }?.rate
    }
    val missing = groups.keys.filter { rate(it) == null }
    val estimate = groups.entries.sumOf { (label, rows) -> rows.sumOf { it.hours() } * (rate(label) ?: 0.0) }
    fun money(value: Double) = "€" + String.format(Locale.GERMANY, "%,.2f", value)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        TopHeaderCard("İş yönetimi")
        PremiumCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { shift(-1) }) { Text("‹", fontSize = 26.sp) }
                Text("$year · Hafta $week", fontWeight = FontWeight.Bold)
                TextButton(onClick = { shift(1) }) { Text("›", fontSize = 26.sp) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Metric("Çalışma", "${fmt(hours)} saat") }
                Box(Modifier.weight(1f)) { Metric("Tahmini iş tutarı", money(estimate)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Metric("Proje", groups.size.toString()) }
                Box(Modifier.weight(1f)) { Metric("Çalışan", entries.map { it.worker }.distinct().size.toString()) }
            }
            Text(if (missing.isEmpty()) "Gider ve KDV hariç tahmin." else "Kısmi toplam: müşteri/ücret eşleşmesi eksik: ${missing.joinToString()}", style = MaterialTheme.typography.bodySmall)
        }
        PremiumCard {
            Title("Haftalık çalışma dağılımı")
            val daily = (0..4).map { day -> entries.filter { it.day == day }.sumOf { it.hours() } }
            val max = (daily.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                daily.forEachIndexed { i, value ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(fmt(value), style = MaterialTheme.typography.labelMedium)
                        Box(Modifier.height(68.dp).fillMaxWidth(.65f).background(Color(0xFFE9EDF1), RoundedCornerShape(6.dp)), contentAlignment = Alignment.BottomCenter) {
                            Box(Modifier.fillMaxWidth().height((68 * value / max).toFloat().dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)))
                        }
                        Text(listOf("Pzt", "Sal", "Çar", "Per", "Cum")[i], style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { navigate(0) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Saat ekle") }
            OutlinedButton(onClick = { navigate(5) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Fatura oluştur") }
        }
        PremiumCard {
            Title("Bu haftanın projeleri")
            if (groups.isEmpty()) Text("Henüz çalışma kaydı yok.")
            groups.forEach { (label, rows) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${fmt(rows.sumOf { it.hours() })} sa", fontWeight = FontWeight.Bold)
                }
                Divider()
            }
        }
        PremiumCard {
            Title("Proforma takibi · tüm dönemler")
            Text("Onay bekleyen: ${state.proformas.count { it.reference.isBlank() && it.invoiceNumber.isBlank() }}")
            Text("Onaylanan: ${state.proformas.count { it.reference.isNotBlank() && it.invoiceNumber.isBlank() }}")
            Text("Faturalanan: ${state.proformas.count { it.invoiceNumber.isNotBlank() }}")
            TextButton(onClick = { navigate(4) }) { Text("Proformaları aç") }
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column(Modifier.fillMaxWidth().background(Color(0xFFF0F3F6), RoundedCornerShape(10.dp)).padding(10.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xFF526477))
        Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.inverseSurface, fontWeight = FontWeight.Bold)
    }
}
