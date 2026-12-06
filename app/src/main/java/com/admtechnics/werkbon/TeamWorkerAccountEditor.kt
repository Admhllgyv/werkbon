package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val accountLanguages = linkedMapOf("tr" to "Türkçe", "nl" to "Hollandaca", "ro" to "Romence",
    "en" to "İngilizce", "fr" to "Fransızca", "de" to "Almanca", "bg" to "Bulgarca")
private val accountDays = listOf("Pazartesi","Salı","Çarşamba","Perşembe","Cuma","Cumartesi","Pazar")

@Composable
internal fun TeamWorkerAccountEditor(session: TeamConnection, user: JSONObject, users: List<JSONObject>,
                                     onDismiss: () -> Unit, onSaved: (String) -> Unit) {
    val id = user.getString("id")
    val scope = rememberCoroutineScope()
    var phone by remember(id) { mutableStateOf(user.optString("phone")) }
    var language by remember(id) { mutableStateOf(user.optString("preferredLanguage", "tr")) }
    var workDays by remember(id) {
        val array = user.optJSONArray("workDays")
        mutableStateOf(if (array == null) emptySet<Int>() else (0 until array.length()).map { array.getInt(it) }.toSet())
    }
    var enabled by remember(id) { mutableStateOf(user.optBoolean("active", true)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AdmSheet("Çalışan web hesabı", { if (!busy) onDismiss() }, user.optString("name")) {
        AdmCard {
            AdmListRow(user.optString("username"), "Web kullanıcı adı", Icons.Default.PersonOutline)
            AdmField("Telefon (+32… / +31…)", phone, { phone = it; error = "" }, icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
            Picker("İletişim dili", accountLanguages[language].orEmpty(), accountLanguages.values.toList(), { label ->
                language = accountLanguages.entries.first { it.value == label }.key
            })
            Text(if (user.optBoolean("whatsappOptIn")) "Çalışan WhatsApp izni vermiş." else "Çalışan WhatsApp izni vermemiş.",
                style = MaterialTheme.typography.bodySmall)
            Text("Numara değiştiğinde izin sıfırlanır. Çalışan iznini kendi hesabından verir.", style = MaterialTheme.typography.bodySmall)
        }
        AdmCard {
            AdmSection("Çalışma günleri", Icons.Default.CalendarToday)
            accountDays.forEachIndexed { index, label ->
                Row(Modifier.fillMaxWidth().toggleable(value = index in workDays, enabled = !busy, role = Role.Checkbox,
                    onValueChange = { checked -> workDays = if (checked) workDays + index else workDays - index }),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = index in workDays, onCheckedChange = null, enabled = !busy)
                    Text(label)
                }
            }
            Text("Seçilmeyen günlerde otomatik hatırlatma gönderilmez.", style = MaterialTheme.typography.bodySmall)
        }
        AdmCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Web hesabı etkin", style = MaterialTheme.typography.titleSmall)
                    Text("Kapatılırsa oturum sonlanır; geçmiş kayıtlar silinmez.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it }, enabled = !busy)
            }
            if (!enabled) Text("Bu hesap giriş yapamaz ve hatırlatma alamaz. APK çalışan kaydı ayrı yönetilir.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Vazgeç", onDismiss, Modifier.weight(1f), primary = false, enabled = !busy)
            AdmAction("Kaydet", {
                scope.launch {
                    busy = true; error = ""
                    try {
                        val clean = phone.trim()
                        require(clean.isBlank() || clean.matches(Regex("\\+[1-9]\\d{7,14}"))) { "Telefonu ülke koduyla girin." }
                        require(clean.isBlank() || users.none { it.optString("id") != id && it.optString("phone") == clean }) { "Bu telefon başka bir hesaba bağlı." }
                        require(language in accountLanguages) { "İletişim dilini seçin." }
                        val payload = JSONObject().put("phone", clean).put("preferredLanguage", language)
                            .put("workDays", JSONArray(workDays.sorted())).put("active", enabled)
                        TeamApi(session).json("/api/admin/users/${TeamApi.id(id)}", "PUT", payload)
                        onSaved(if (enabled) "Çalışan hesabı güncellendi." else "Web hesabı kapatıldı. Geçmiş kayıtlar korundu.")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Çalışan hesabı kaydedilemedi." }
                    finally { busy = false }
                }
            }, Modifier.weight(1f), Icons.Default.Check, enabled = !busy)
        }
    }
}
