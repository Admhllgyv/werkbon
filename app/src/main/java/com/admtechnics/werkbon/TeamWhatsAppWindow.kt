package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class WhatsAppWindow(
    val revision: Int, val start: String, val end: String, val current: String, val startsOn: String?
) {
    companion object {
        fun from(json: JSONObject): WhatsAppWindow {
            val current = json.getJSONObject("current")
            val planned = json.getJSONObject("planned")
            val effectiveFrom = json.optString("effectiveFrom").takeIf {
                !json.isNull("effectiveFrom") && it > json.getString("today")
            }
            return WhatsAppWindow(json.getInt("revision"), planned.getString("start"), planned.getString("end"),
                "${current.getString("start")}–${current.getString("end")}", effectiveFrom)
        }
    }
}

@Composable
internal fun TeamWhatsAppWindow(connection: TeamConnection) {
    var window by remember(connection) { mutableStateOf<WhatsAppWindow?>(null) }
    var error by remember(connection) { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf(false) }
    LaunchedEffect(connection, refresh) {
        error = ""
        try {
            window = WhatsAppWindow.from(TeamApi(connection).json("/api/admin/whatsapp-window"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Gönderim saatleri alınamadı."
        }
    }
    AdmCard {
        val saved = window
        if (saved == null) {
            AdmSection("Otomatik bildirim saatleri", Icons.Default.Schedule)
            if (error.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
                Text(error, color = MaterialTheme.colorScheme.error)
                AdmAction("Yeniden dene", { refresh++ }, primary = false)
            }
        } else {
            AdmListRow("Otomatik bildirim saatleri", "Bugün ${saved.current}", Icons.Default.Schedule,
                onClick = { edit = true })
            if (saved.startsOn != null)
                Text("${saved.startsOn} itibarıyla ${saved.start}–${saved.end}", style = MaterialTheme.typography.bodySmall)
        }
    }
    val saved = window
    if (edit && saved != null) WhatsAppWindowEditor(connection, saved, { edit = false }) {
        window = it
        edit = false
    }
}

@Composable
private fun WhatsAppWindowEditor(
    connection: TeamConnection, original: WhatsAppWindow, dismiss: () -> Unit, saved: (WhatsAppWindow) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var start by remember(original) { mutableIntStateOf(reminderClockMinutes(original.start)) }
    var end by remember(original) { mutableIntStateOf(reminderClockMinutes(original.end)) }
    var error by remember(original) { mutableStateOf("") }
    var saving by remember(original) { mutableStateOf(false) }
    AdmSheet("Otomatik bildirim saatleri", { if (!saving) dismiss() }, "Belçika ve Hollanda saati") {
        Text("Yeni aralık ertesi gün uygulanır. Son saatten itibaren otomatik bildirim gönderimi durur.",
            style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("İlk saat")
                AdmAction(reminderClock(start), { pickTime(context, start) { start = it; error = "" } },
                    primary = false, enabled = !saving)
            }
            Column(Modifier.weight(1f)) {
                Text("Son saat")
                AdmAction(reminderClock(end), { pickTime(context, end) { end = it; error = "" } },
                    primary = false, enabled = !saving)
            }
        }
        if (start >= end) Text("İlk saat aynı gün içinde son saatten önce olmalı.", color = MaterialTheme.colorScheme.error)
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Vazgeç", dismiss, Modifier.weight(1f), primary = false, enabled = !saving)
            AdmAction("Kaydet", {
                scope.launch {
                    saving = true
                    error = ""
                    try {
                        val payload = JSONObject().put("revision", original.revision).put("start", reminderClock(start))
                            .put("end", reminderClock(end))
                        saved(WhatsAppWindow.from(TeamApi(connection).json("/api/admin/whatsapp-window", "PUT", payload)))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (problem: Exception) {
                        error = problem.message ?: "Gönderim saatleri kaydedilemedi."
                    } finally {
                        saving = false
                    }
                }
            }, Modifier.weight(1f), icon = Icons.Default.Check, enabled = !saving && start < end)
        }
    }
}
