package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private val templateLanguages = linkedMapOf(
    "tr" to "Türkçe", "nl" to "Hollandaca", "ro" to "Romence", "en" to "İngilizce",
    "fr" to "Fransızca", "de" to "Almanca", "bg" to "Bulgarca"
)

private val templateTitles = mapOf(
    "start_advance" to "Başlangıç ön bildirimi", "start_question" to "Başlangıç sorusu",
    "start_retry" to "Eksik başlangıç hatırlatması", "end_advance" to "Bitiş ön bildirimi",
    "end_question" to "Bitiş ve mola sorusu", "end_retry" to "Eksik bitiş hatırlatması",
    "work_approved" to "Çalışma onayı veya aktarımı", "work_returned" to "Düzeltme için iade",
    "work_received" to "Çalışma kaydı alındı",
    "weekly_missing" to "Haftalık eksik çalışma kaydı",
    "work_cancelled" to "Çalışma iptali", "signature_missing" to "Eksik müşteri imzası",
    "bestelling_received" to "Yeni sipariş belgesi", "leave_decision" to "İzin kararı",
    "leave_requested" to "Yöneticiye yeni izin talebi",
    "correction_req" to "Yöneticiye düzeltme veya iptal talebi",
    "signature_added" to "Yöneticiye yeni müşteri imzası",
    "work_submitted" to "Yöneticiye yeni çalışma kaydı",
    "missing_work" to "Yöneticiye eksik çalışma uyarısı",
    "manager_daily" to "Günlük firma özeti",
    "manager_weekly" to "Haftalık firma özeti"
)

private data class TemplateDraft(
    val kind: String, val revision: Int, val message: String, val pending: Boolean,
    val variables: Map<String, String>, val templateName: String?
) {
    val title get() = templateTitles.getValue(kind)
    val status get() = when {
        pending -> "Meta onayı için hazırlanıyor"
        message.isNotEmpty() -> "Taslak kayıtlı"
        else -> "Taslak oluştur"
    }

    companion object {
        fun list(json: JSONObject, locale: String): List<TemplateDraft> {
            require(json.getString("locale") == locale) { "Şablon dili değişti. Listeyi yenileyin." }
            val array = json.getJSONArray("templates")
            return (0 until array.length()).mapNotNull { index ->
                val row = array.getJSONObject(index)
                val kind = row.getString("kind")
                if (kind !in templateTitles) return@mapNotNull null
                val variables = row.getJSONObject("variables")
                TemplateDraft(kind, row.getInt("revision"), row.getString("message"),
                    row.getString("state") == "pending_review", variables.keys().asSequence().associateWith(variables::getString),
                    row.optJSONObject("configured")?.let { "${it.getString("name")} · ${it.getString("language")}" })
            }
        }
    }
}

private val previewVariable = Regex("""(?<![\p{L}\p{N}_.+-])@([\p{L}\p{N}_]+)""")

@Composable
internal fun TeamWhatsAppTemplateLibrary(connection: TeamConnection) {
    var expanded by remember { mutableStateOf(false) }
    AdmCard {
        AdmSection("Şablon kütüphanesi", Icons.Default.Description)
        AdmAction(if (expanded) "Kütüphaneyi kapat" else "Şablonları aç", { expanded = !expanded },
            primary = false)
    }
    if (expanded) TemplateDraftList(connection)
}

@Composable
private fun TemplateDraftList(connection: TeamConnection) {
    var locale by remember { mutableStateOf("tr") }
    var menu by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var drafts by remember(locale, version) { mutableStateOf<List<TemplateDraft>?>(null) }
    var error by remember(locale, version) { mutableStateOf("") }
    var chosen by remember(locale, version) { mutableStateOf<TemplateDraft?>(null) }
    LaunchedEffect(connection, locale, version) {
        try {
            drafts = TemplateDraft.list(TeamApi(connection).json("/api/admin/whatsapp-templates/$locale"), locale)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Şablonlar alınamadı."
        }
    }
    AdmCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Şablon dili", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Box {
                OutlinedButton(onClick = { menu = true }) { Text(templateLanguages.getValue(locale)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    templateLanguages.forEach { (code, name) ->
                        DropdownMenuItem(text = { Text(name) }, onClick = { menu = false; locale = code })
                    }
                }
            }
        }
        Text("Taslaklar burada hazırlanır. Gönderimler Meta’da onaylanan ve sunucuda tanımlı şablonu kullanır.",
            style = MaterialTheme.typography.bodySmall)
        if (error.isNotEmpty()) {
            Text(error, color = MaterialTheme.colorScheme.error)
            AdmAction("Yeniden dene", { version++ }, primary = false)
        } else if (drafts == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            drafts.orEmpty().forEachIndexed { index, draft ->
                if (index > 0) AdmDivider()
                AdmListRow(draft.title, draft.status, Icons.Default.Message, onClick = { chosen = draft })
            }
        }
    }
    chosen?.let { selected ->
        TemplateDraftEditor(connection, locale, selected, { chosen = null }) { updated ->
            drafts = updated
            chosen = null
        }
    }
}

@Composable
private fun TemplateDraftEditor(
    connection: TeamConnection, locale: String, draft: TemplateDraft,
    dismiss: () -> Unit, saved: (List<TemplateDraft>) -> Unit
) {
    var message by remember(draft) { mutableStateOf(draft.message) }
    var pending by remember(draft) { mutableStateOf(draft.pending) }
    var saving by remember(draft) { mutableStateOf(false) }
    var error by remember(draft) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AdmSheet(draft.title, { if (!saving) dismiss() }, templateLanguages.getValue(locale)) {
        AdmCard {
            Text("Sunucuda tanımlı şablon", style = MaterialTheme.typography.titleSmall)
            Text(draft.templateName ?: "Henüz tanımlı şablon yok.", style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedTextField(message, { message = it.take(1024); error = "" }, Modifier.fillMaxWidth(),
            enabled = !saving, label = { Text("Taslak metni") }, minLines = 3, maxLines = 6,
            supportingText = { Text(draft.variables.keys.joinToString("  ") { "@$it" }) })
        if (message.isNotBlank()) AdmCard {
            Text("Örnek önizleme", style = MaterialTheme.typography.titleSmall)
            Text(previewVariable.replace(message) { draft.variables[it.groupValues[1]] ?: it.value })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Meta onayı için hazırlanıyor", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = pending, onCheckedChange = { pending = it }, enabled = !saving)
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Vazgeç", dismiss, Modifier.weight(1f), primary = false, enabled = !saving)
            AdmAction("Kaydet", {
                scope.launch {
                    saving = true
                    error = ""
                    try {
                        val payload = JSONObject().put("revision", draft.revision).put("message", message)
                            .put("state", if (pending) "pending_review" else "draft")
                        saved(TemplateDraft.list(TeamApi(connection).json(
                            "/api/admin/whatsapp-templates/$locale/${draft.kind}", "PUT", payload
                        ), locale))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (problem: Exception) {
                        error = problem.message ?: "Taslak kaydedilemedi."
                    } finally {
                        saving = false
                    }
                }
            }, Modifier.weight(1f), icon = Icons.Default.Check, enabled = !saving && (!pending || message.isNotBlank()))
        }
    }
}
