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
internal fun TeamWorkerAccountEditor(session: TeamConnection, user: JSONObject,
                                     onDismiss: () -> Unit, onSaved: (String) -> Unit, allowEnable:Boolean=true, ownerAccount:Boolean=false) {
    val id = user.getString("id")
    val scope = rememberCoroutineScope()
    var username by remember(id){mutableStateOf(user.optString("username"))}
    var administrator by remember(id,ownerAccount){mutableStateOf(ownerAccount||user.optString("role")=="admin")}
    var displayName by remember(id){mutableStateOf(user.optString("name"))}
    var phone by remember(id) { mutableStateOf(user.optString("phone")) }
    var language by remember(id) { mutableStateOf(user.optString("preferredLanguage", "tr")) }
    var workDays by remember(id) {
        val array = user.optJSONArray("workDays")
        mutableStateOf(if (array == null) emptySet<Int>() else (0 until array.length()).map { array.getInt(it) }.toSet())
    }
    var enabled by remember(id) { mutableStateOf(user.optBoolean("active", true)&&allowEnable) }
    var newPassword by remember(id){mutableStateOf("")}
    var resetPassword by remember(id){mutableStateOf(false)}
    var withdrawConsent by remember(id){mutableStateOf(false)}
    var recordConsent by remember(id){mutableStateOf(false)}
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AdmSheet("Çalışan web hesabı", { if (!busy) onDismiss() }, user.optString("name")) {
        AdmCard {
            AdmField("Web kullanıcı adı",username,{username=it},icon=Icons.Default.PersonOutline)
            AdmField("Portalda görünen ad",displayName,{displayName=it},icon=Icons.Default.Badge)
            if(ownerAccount)Text("Firma sahibi · Yönetici",style=MaterialTheme.typography.titleSmall)
            else Row(verticalAlignment=Alignment.CenterVertically){
                Switch(administrator,{administrator=it},enabled=!busy)
                Text("Yönetici",modifier=Modifier.padding(start=10.dp))
            }
            AdmField("Telefon (+32… / +31…)", phone, { phone = it; error = ""; recordConsent=false }, icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
            Picker("İletişim dili", accountLanguages[language].orEmpty(), accountLanguages.values.toList(), { label ->
                language = accountLanguages.entries.first { it.value == label }.key
            })
            Text(if (user.optBoolean("whatsappOptIn")) "Çalışan WhatsApp izni vermiş." else "Çalışan WhatsApp izni vermemiş.",
                style = MaterialTheme.typography.bodySmall)
            Text("İzni aldıktan sonra burada kaydedebilirsiniz. Numara değişirse önce numarayı kaydedin. Çalışan portalda mesajları kapatabilir.", style = MaterialTheme.typography.bodySmall)
            if(!user.optBoolean("whatsappOptIn")&&phone.isNotBlank()&&phone.trim()==user.optString("phone")){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(recordConsent,{recordConsent=it},enabled=!busy&&enabled)
                    Text("Çalışanın WhatsApp iletişim iznini aldım")
                }
                Text("Yalnız çalışan gerçekten kabul ettiyse işaretleyin. Portala ayrıca giriş yapması gerekmez.",style=MaterialTheme.typography.bodySmall)
            }
            if(user.optBoolean("whatsappOptIn"))Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(withdrawConsent,{withdrawConsent=it},enabled=!busy)
                Text("WhatsApp iletişim iznini kapat")
            }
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
                Switch(checked = enabled, onCheckedChange = { enabled = it }, enabled = !busy&&allowEnable)
            }
            if (!enabled) Text("Bu hesap giriş yapamaz ve hatırlatma alamaz. APK çalışan kaydı ayrı yönetilir.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if(!allowEnable)Text("Önce yerel çalışanı etkinleştirin. Portal erişimi ayrı açılır.",style=MaterialTheme.typography.bodySmall)
            AdmAction(if(resetPassword)"Şifre alanını kapat" else "Şifre oluştur / sıfırla",{resetPassword=!resetPassword;newPassword=""},icon=Icons.Default.Lock,primary=false,enabled=!busy)
            if(resetPassword){
                AdmField("Yeni şifre (en az 8 karakter)",newPassword,{newPassword=it},icon=Icons.Default.Lock,secret=true,keyboardType=KeyboardType.Password)
                Text("Kaydettiğinizde eski oturumlar sonlandırılır. Şifre APK verilerine ve yedeklere yazılmaz.",style=MaterialTheme.typography.bodySmall)
            }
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
                        require(language in accountLanguages) { "İletişim dilini seçin." }
                        require(WorkerAccountResolution.validUsername(username)){"Kullanıcı adı geçersiz."}
                        require(displayName.isNotBlank()){"Portalda görünen adı girin."}
                        val payload = JSONObject().put("username",WorkerAccountResolution.normalizeUsername(username))
                            .put("name",displayName.trim()).put("role",if(administrator)"admin" else "employee").put("phone", clean).put("preferredLanguage", language)
                            .put("workDays", JSONArray(workDays.sorted())).put("active", enabled)
                        if(withdrawConsent)payload.put("whatsappOptIn",false)
                        if(recordConsent){
                            require(enabled&&clean.isNotBlank()&&clean==user.optString("phone")){"Önce telefon ve hesap durumunu kaydedin."}
                            payload.put("whatsappOptIn",true).put("whatsappConsentPhone",clean)
                        }
                        if(resetPassword){require(WorkerAccountResolution.validPassword(newPassword)){"Yeni şifre 8–256 karakter olmalı."};payload.put("password",newPassword)}
                        val saved=TeamApi(session).json("/api/admin/users/${TeamApi.id(id)}", "PUT", payload).getJSONObject("user")
                        if(recordConsent&&!administrator)require(saved.optBoolean("whatsappOptIn")){"İletişim izni sunucuda doğrulanamadı."}
                        newPassword=""
                        onSaved(if (enabled && resetPassword) "Şifre güncellendi. Bu hesapla açık oturumlar için yeni şifreyle tekrar giriş yapın."
                            else if (enabled) "Çalışan hesabı güncellendi." else "Web hesabı kapatıldı. Geçmiş kayıtlar korundu.")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Çalışan hesabı kaydedilemedi." }
                    finally { busy = false }
                }
            }, Modifier.weight(1f), Icons.Default.Check, enabled = !busy)
        }
    }
}
