package com.admtechnics.werkbon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun StaffCorrectionRequests(session: TeamConnection, requests: List<JSONObject>,
                                    onTarget: (JSONObject, Boolean) -> Unit, onDone: (String) -> Unit) {
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    if (requests.isNotEmpty()) {
        AdmSection("Çalışan düzeltme talepleri", Icons.Default.Edit)
        AdmCard(padding = 0.dp) {
            requests.forEachIndexed { index, request ->
                if (index > 0) AdmDivider()
                AdmListRow(request.getString("workerName"),
                    request.getString("workDate") + " · " + if (request.getString("targetType") == "receipt") "Fiş" else "Çalışma",
                    Icons.Default.Edit, onClick = { selected = request })
            }
        }
    }
    selected?.let { request ->
        val coroutine = rememberCoroutineScope()
        var reason by remember(request) { mutableStateOf("") }
        var error by remember(request) { mutableStateOf("") }
        var saving by remember(request) { mutableStateOf(false) }
        fun review(decision: String) {
            coroutine.launch {
                saving = true
                try {
                    TeamApi(session).json("/api/admin/correction-requests/${TeamApi.id(request.getString("id"))}/decision",
                        "POST", JSONObject().put("decision", decision).put("reason", reason.trim()))
                    selected = null
                    onDone("Talep kararı kaydedildi.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "Talep kararı kaydedilemedi."
                } finally {
                    saving = false
                }
            }
        }
        AdmSheet("Düzeltme talebi", { if (!saving) selected = null }, request.getString("workerName")) {
            Text(request.getString("workDate") + " · " + if (request.getString("action") == "cancel") "İptal istendi" else "Düzeltme istendi")
            Text(request.getString("reason"), style = MaterialTheme.typography.bodyMedium)
            AdmAction("Bağlı kaydı aç", {
                coroutine.launch {
                    saving = true
                    try {
                        val target = TeamApi(session).json("/api/admin/correction-requests/${TeamApi.id(request.getString("id"))}/target")
                        selected = null
                        onTarget(target.getJSONObject("record"), target.getBoolean("receipt"))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "Bağlı kayıt alınamadı."
                    } finally {
                        saving = false
                    }
                }
            }, Modifier.fillMaxWidth(), primary = false, enabled = !saving)
            Text("Talep kararı bağlı kaydı değiştirmez.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(reason, { reason = it.take(500) }, Modifier.fillMaxWidth(),
                label = { Text("Karar açıklaması") }, enabled = !saving)
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdmAction("Reddet", { review("declined") }, Modifier.weight(1f), primary = false, enabled = !saving && reason.isNotBlank())
                AdmAction("İncelendi", { review("reviewed") }, Modifier.weight(1f), enabled = !saving && reason.isNotBlank())
            }
        }
    }
}
