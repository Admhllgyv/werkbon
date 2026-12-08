package com.admtechnics.werkbon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val weeklyMissingRoute = "/api/admin/whatsapp-weekly-missing"
private val weekdays = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")

private data class WeeklyMissingSchedule(val revision: Int, val weekday: Int, val clock: String, val current: String, val effectiveFrom: String?) {
    companion object {
        fun read(json: JSONObject): WeeklyMissingSchedule {
            val current = json.getJSONObject("current")
            val planned = json.getJSONObject("planned")
            val effectiveFrom = json.optString("effectiveFrom").takeIf { !json.isNull("effectiveFrom") && it > json.getString("today") }
            return WeeklyMissingSchedule(json.getInt("revision"), planned.getInt("weekday"), planned.getString("clock"),
                "${weekdays[current.getInt("weekday") - 1]} · ${current.getString("clock")}", effectiveFrom)
        }
    }
}

@Composable
internal fun TeamWhatsAppWeeklyMissing(connection: TeamConnection) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var schedule by remember(connection) { mutableStateOf<WeeklyMissingSchedule?>(null) }
    var error by remember(connection) { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var open by remember(connection) { mutableStateOf(false) }
    LaunchedEffect(connection, refresh) {
        error = ""
        try {
            schedule = WeeklyMissingSchedule.read(TeamApi(connection).json(weeklyMissingRoute))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Haftalık hatırlatma ayarı okunamadı."
        }
    }
    val saved = schedule
    AdmCard {
        if (saved == null) {
            AdmSection("Haftalık eksik çalışma hatırlatması", Icons.Default.Schedule)
            if (error.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
                Text(error, color = MaterialTheme.colorScheme.error)
                AdmAction("Yeniden dene", { refresh++ }, primary = false)
            }
        } else {
            AdmListRow("Haftalık eksik çalışma hatırlatması", saved.current, Icons.Default.Schedule, onClick = { open = true })
            saved.effectiveFrom?.let {
                Text("$it itibarıyla ${weekdays[saved.weekday - 1]} · ${saved.clock}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (open && saved != null) {
        var weekday by remember(saved) { mutableIntStateOf(saved.weekday) }
        var minute by remember(saved) { mutableIntStateOf(reminderClockMinutes(saved.clock)) }
        var saving by remember(saved) { mutableStateOf(false) }
        var saveError by remember(saved) { mutableStateOf("") }
        AdmSheet("Haftalık eksik çalışma hatırlatması", { if (!saving) open = false }, "Belçika ve Hollanda saati") {
            Text("Yeni saat ertesi gün uygulanır. Hafta içinde eksik çalışma varsa seçilen gün bildirim hazırlanabilir.",
                style = MaterialTheme.typography.bodySmall)
            Picker("Gün", weekdays[weekday - 1], weekdays, { chosen ->
                if (!saving) { weekday = weekdays.indexOf(chosen) + 1; saveError = "" }
            }, Modifier.fillMaxWidth())
            AdmAction("Saat · ${reminderClock(minute)}", { pickTime(context, minute) { minute = it; saveError = "" } },
                primary = false, enabled = !saving)
            if (saveError.isNotBlank()) Text(saveError, color = MaterialTheme.colorScheme.error)
            if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdmAction("Vazgeç", { open = false }, Modifier.weight(1f), primary = false, enabled = !saving)
                AdmAction("Kaydet", {
                    scope.launch {
                        saving = true
                        saveError = ""
                        try {
                            val payload = JSONObject().put("revision", saved.revision).put("weekday", weekday).put("clock", reminderClock(minute))
                            schedule = WeeklyMissingSchedule.read(TeamApi(connection).json(weeklyMissingRoute, "PUT", payload))
                            open = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (problem: Exception) {
                            saveError = problem.message ?: "Haftalık hatırlatma ayarı kaydedilemedi."
                        } finally {
                            saving = false
                        }
                    }
                }, Modifier.weight(1f), icon = Icons.Default.Check, enabled = !saving)
            }
        }
    }
}
