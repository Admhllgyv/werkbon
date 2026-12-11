package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val eventTitles = mapOf(
    "work_approved" to "Çalışma kaydedildi / güncellendi",
    "work_received" to "Çalışma kaydı alındı",
    "weekly_missing" to "Haftalık eksik çalışma kaydı",
    "work_returned" to "Düzeltme için iade",
    "work_cancelled" to "Çalışma silindi / iptal edildi",
    "signature_missing" to "Eksik müşteri imzası",
    "bestelling_received" to "Yeni sipariş belgesi",
    "leave_decision" to "İzin kararı",
    "leave_requested" to "Yöneticiye yeni izin talebi",
    "correction_req" to "Yöneticiye düzeltme veya iptal talebi",
    "signature_added" to "Yöneticiye yeni müşteri imzası",
    "work_submitted" to "Yöneticiye yeni çalışma kaydı",
    "missing_work" to "Yöneticiye eksik çalışma uyarısı"
)

private data class EventSetting(val key: String, val enabled: Boolean, val companyEnabled: Boolean)

private data class EventSettings(val revision: Int, val events: List<EventSetting>) {
    companion object {
        fun from(json: JSONObject, scope: String): EventSettings {
            require(json.getString("scopeId") == scope) { "Bildirim ayarı başka bir hesaba ait." }
            val items = json.getJSONArray("events")
            return EventSettings(json.getInt("revision"), List(items.length()) { index ->
                val item = items.getJSONObject(index)
                EventSetting(item.getString("key"), item.getBoolean("enabled"), item.getBoolean("companyEnabled"))
            })
        }
    }
}

@Composable
internal fun TeamWhatsAppEventSettings(connection: TeamConnection, userId: String? = null) {
    var open by remember(connection, userId) { mutableStateOf(false) }
    AdmCard(padding = 0.dp) {
        AdmListRow("İş akışı bildirimleri",
            if (userId == null) "Çalışma, izin, imza ve sipariş" else "Çalışma, izin ve imza", Icons.Default.Notifications,
            onClick = { open = true })
    }
    if (open) TeamWhatsAppEventEditor(connection, userId ?: "company") { open = false }
}

@Composable
private fun TeamWhatsAppEventEditor(connection: TeamConnection, target: String, dismiss: () -> Unit) {
    val route = "/api/admin/whatsapp-event-settings/${TeamApi.id(target)}"
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf<EventSettings?>(null) }
    var disabled by remember { mutableStateOf(emptySet<String>()) }
    var error by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(connection, target, refresh) {
        error = ""
        settings = null
        try {
            val loaded = EventSettings.from(TeamApi(connection).json(route), target)
            settings = loaded
            disabled = loaded.events.filterNot { it.enabled }.map { it.key }.toSet()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Bildirim ayarları alınamadı."
        }
    }
    AdmSheet("İş akışı bildirimleri", { if (!saving) dismiss() },
        if (target == "company") "Şirket ayarı" else "Çalışan ayarı") {
        val loaded = settings
        if (loaded == null && error.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (loaded != null) {
            Text("Değişiklik kaydedildiğinde uygulanır. Gönderim için WhatsApp izni ve onaylı şablon gerekir.",
                style = MaterialTheme.typography.bodySmall)
            loaded.events.forEach { event ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(eventTitles[event.key] ?: event.key, style = MaterialTheme.typography.titleSmall)
                        if (target != "company" && !event.companyEnabled)
                            Text("Şirket düzeyinde kapalı", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = event.key !in disabled, onCheckedChange = {
                        disabled = if (it) disabled - event.key else disabled + event.key
                        error = ""
                    }, enabled = !saving)
                }
            }
        }
        if (error.isNotBlank()) {
            Text(error, color = MaterialTheme.colorScheme.error)
            AdmAction("Ayarları yeniden yükle", { refresh++ }, primary = false, enabled = !saving)
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (loaded != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Vazgeç", dismiss, Modifier.weight(1f), primary = false, enabled = !saving)
            AdmAction("Kaydet", {
                scope.launch {
                    saving = true
                    error = ""
                    try {
                        val payload = JSONObject().put("revision", loaded.revision).put("disabled", JSONArray(disabled.toList()))
                        EventSettings.from(TeamApi(connection).json(route, "PUT", payload), target)
                        dismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (problem: Exception) {
                        error = problem.message ?: "Bildirim ayarları kaydedilemedi."
                    } finally {
                        saving = false
                    }
                }
            }, Modifier.weight(1f), icon = Icons.Default.Check,
                enabled = !saving && disabled != loaded.events.filterNot { it.enabled }.map { it.key }.toSet())
        }
    }
}
