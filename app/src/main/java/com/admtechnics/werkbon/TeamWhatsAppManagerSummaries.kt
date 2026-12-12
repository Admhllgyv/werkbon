package com.admtechnics.werkbon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val managerSchedules = "/api/admin/whatsapp-manager-summaries"
private val summaryWeekdays = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")
private fun summaryTitle(mode: String) = if (mode == "daily") "Günlük özet" else "Haftalık firma özeti"
private fun scheduleLabel(rule: JSONObject): String {
    if (!rule.getBoolean("enabled")) return "Kapalı"
    val weekday = rule.getInt("weekday")
    return listOfNotNull(summaryWeekdays.getOrNull(weekday - 1), rule.getString("clock")).joinToString(" · ")
}

@Composable
internal fun TeamWhatsAppManagerSummaries(connection: TeamConnection, diagnostics: JSONObject) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var settings by remember(connection) { mutableStateOf<JSONObject?>(null) }
    var editing by remember(connection) { mutableStateOf<JSONObject?>(null) }
    var error by remember(connection) { mutableStateOf("") }
    var reload by remember(connection) { mutableIntStateOf(0) }
    LaunchedEffect(connection, reload) {
        error = ""
        try {
            settings = TeamApi(connection).json(managerSchedules)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Özet ayarları okunamadı."
        }
    }
    AdmCard {
        AdmSection("Yönetici özetleri", Icons.Default.Schedule)
        if(diagnostics.has("managerSummaryRecipientReady")&&!diagnostics.optBoolean("managerSummaryRecipientReady"))
            Text("Özet alıcısı doğrulanmadı. Sunucudaki yönetici kullanıcı adı, telefon ve WhatsApp iznini kontrol edin.",style=MaterialTheme.typography.bodySmall)
        else if(!diagnostics.optBoolean("managerDailyConfigured"))
            Text("Günlük özet için sunucu gönderim ayarı ve onaylı şablon gerekli.",style=MaterialTheme.typography.bodySmall)
        val rows = settings?.getJSONArray("schedules")
        if (rows == null) {
            if (error.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
                Text(error, color = MaterialTheme.colorScheme.error)
                AdmAction("Yeniden dene", { reload++ }, primary = false)
            }
        } else for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            val current = scheduleLabel(row.getJSONObject("current"))
            val planned = scheduleLabel(row.getJSONObject("planned"))
            val whenChanged = row.optString("effectiveFrom").takeIf { !row.isNull("effectiveFrom") && it > row.getString("today") }
            val description = if (whenChanged != null && current != planned) "$current · $whenChanged itibarıyla $planned" else current
            AdmListRow(summaryTitle(row.getString("mode")), description, Icons.Default.Schedule, onClick = { editing = row })
        }
    }
    val schedule = editing ?: return
    val mode = schedule.getString("mode")
    val planned = schedule.getJSONObject("planned")
    var enabled by remember(schedule) { mutableStateOf(planned.getBoolean("enabled")) }
    var weekday by remember(schedule) { mutableIntStateOf(planned.getInt("weekday")) }
    var minute by remember(schedule) { mutableIntStateOf(reminderClockMinutes(planned.getString("clock"))) }
    var saving by remember(schedule) { mutableStateOf(false) }
    var saveError by remember(schedule) { mutableStateOf("") }
    AdmSheet(summaryTitle(mode), { if (!saving) editing = null }, "Belçika ve Hollanda saati") {
        AdmListRow("Özet gönderimi", if (enabled) "Açık" else "Kapalı", Icons.Default.Schedule, trailing = {
            Switch(checked = enabled, onCheckedChange = { enabled = it; saveError = "" }, enabled = !saving)
        })
        if (mode == "weekly") {
            Picker("Gün", summaryWeekdays[weekday - 1], summaryWeekdays, { choice ->
                if (!saving) { weekday = summaryWeekdays.indexOf(choice) + 1; saveError = "" }
            }, Modifier.fillMaxWidth())
        }
        AdmAction("Saat · ${reminderClock(minute)}", { pickTime(context, minute) { minute = it; saveError = "" } }, primary = false, enabled = !saving)
        Text("Kaydet, planı günceller. İlk gönderim ertesi gün veya seçilen haftalık günde yapılır.", style = MaterialTheme.typography.bodySmall)
        if (saveError.isNotBlank()) Text(saveError, color = MaterialTheme.colorScheme.error)
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AdmAction("Vazgeç", { editing = null }, Modifier.weight(1f), primary = false, enabled = !saving)
            AdmAction("Kaydet", {
                scope.launch {
                    saving = true
                    saveError = ""
                    try {
                        val payload = JSONObject().put("revision", schedule.getInt("revision")).put("enabled", enabled)
                            .put("weekday", weekday).put("clock", reminderClock(minute))
                        settings = TeamApi(connection).json("$managerSchedules/$mode", "PUT", payload)
                        editing = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (problem: Exception) {
                        saveError = problem.message ?: "Özet ayarı kaydedilemedi."
                    } finally { saving = false }
                }
            }, Modifier.weight(1f), icon = Icons.Default.Check, enabled = !saving)
        }
    }
}

@Composable
internal fun LinkedManagerSummarySheet(link: ManagerAppLink, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val connection = remember(link) { TeamCredentials.load(context) }
    val verified = connection?.takeIf { link.matchesPortal(it.url) }
    var data by remember(link) { mutableStateOf<JSONObject?>(null) }
    var error by remember(link) { mutableStateOf("") }
    LaunchedEffect(verified, link) {
        if (verified == null) return@LaunchedEffect
        try {
            data = TeamApi(verified).json("/api/admin/whatsapp-manager-summary/${TeamApi.id(link.requestId)}")
                .getJSONObject("summary").also { require(it.getString("id") == link.requestId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Firma özeti okunamadı."
        }
    }
    val record = data
    AdmSheet(record?.let { summaryTitle(it.getString("mode")) } ?: "Firma özeti", onDismiss, "Werkbon · Ekip") {
        when {
            connection == null -> Text("Özeti açmak için Werkbon’da yönetici hesabınıza bağlanın.")
            verified == null -> Text("Bu bağlantı kayıtlı Ekip sunucunuza ait değil.")
            error.isNotBlank() -> Text(error, color = MaterialTheme.colorScheme.error)
            record == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> {
                val format = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("tr-TR"))
                val start = LocalDate.parse(record.getString("start")).format(format)
                val end = LocalDate.parse(record.getString("end")).format(format)
                Text(if (start == end) start else "$start – $end", style = MaterialTheme.typography.titleSmall)
                AdmListRow("Onaylı çalışma süresi", "Portal ve eşitlenen Werkbon kayıtları", Icons.Default.Schedule,
                    trailing = { Text("${hoursText(record.getInt("minutes") / 60.0)} sa") })
                AdmListRow("Onaylı çalışma kaydı", "Bu tarih aralığı", Icons.Default.Check,
                    trailing = { Text(record.getInt("confirmedWork").toString()) })
                AdmListRow("Onay bekleyen çalışma", "Bu tarih aralığı", Icons.Default.Schedule,
                    trailing = { Text(record.getInt("pendingWork").toString()) })
            }
        }
    }
}
