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

/** WhatsApp connection, delivery checks and company settings. */
@Composable
internal fun TeamWhatsAppPanel() {
    val ctx = LocalContext.current
    val connection = remember { TeamCredentials.load(ctx) }
    var refresh by remember { mutableStateOf(0) }
    var result by remember(refresh) { mutableStateOf<JSONObject?>(null) }
    var loading by remember(refresh) { mutableStateOf(connection != null) }
    var error by remember(refresh) { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    var checking by remember{mutableStateOf(false)}
    var checkResult by remember{mutableStateOf("")}
    LaunchedEffect(connection, refresh) {
        if (connection == null) return@LaunchedEffect
        try {
            val data = TeamApi(connection).json("/api/admin/whatsapp-status")
            require(data.has("checks")) { "Sunucu sürümünü güncelleyin." }
            result = data
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "WhatsApp durumu alınamadı." }
        finally { loading = false }
    }
    AdmCard {
        AdmSection("Bağlantı durumu", Icons.Default.Chat)
        Text("Bağlantı durumunu ve işlenen bildirimleri gösterir.", style = MaterialTheme.typography.bodySmall)
        if (connection == null) Text("Önce Ekip → Hesaplar ve senkronizasyon bölümünden sunucuya bağlanın.", color = MaterialTheme.colorScheme.error)
        else AdmAction("Yenile", { refresh++ }, icon = Icons.Default.Refresh, primary = false, enabled = !loading)
        if(connection!=null)AdmAction("Meta bağlantısını dene",{
            checking=true
            checkResult=""
            scope.launch {
                try{
                    val checked=TeamApi(connection).json("/api/admin/whatsapp-connection-check")
                    checkResult=when(checked.optString("status")){
                        "verified"->checked.optString("senderNumber").takeIf{it.isNotBlank()}
                            ?.let{"Meta gönderici numarası $it. Test alıcısını çalışan listesinden seçin."}
                            ?: "Meta, gönderici hesabına erişimi doğruladı. Test alıcısı çalışan listesinden seçilir."
                        "not_configured"->"Meta bağlantı ayarları eksik."
                        "rejected"->"Meta erişimi reddetti. Anahtarı ve gönderici ayarını kontrol edin."
                        "rate_limited"->"Meta geçici istek sınırına ulaştı."
                        else->"Meta bağlantısı doğrulanamadı."
                    }
                }catch(e:CancellationException){throw e}
                catch(_:Exception){checkResult="Bağlantı denemesi için uyumlu portal sürümü gerekli."}
                finally{checking=false}
            }
        },icon=Icons.Default.VerifiedUser,primary=false,enabled=!checking)
        if(checkResult.isNotBlank())Text(checkResult,style=MaterialTheme.typography.bodySmall)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
    TeamWhatsAppManualActions(connection) { checkResult = ""; refresh++ }
    result?.let { data ->
        if (connection != null) {
            TeamWhatsAppWindow(connection)
            if (data.has("weeklyMissingEnabled")) TeamWhatsAppWeeklyMissing(connection)
            if (data.has("managerSummariesEnabled")) TeamWhatsAppManagerSummaries(connection,data)
            TeamWhatsAppEventSettings(connection)
            TeamWhatsAppTemplateLibrary(connection)
        }
        val checks = data.optJSONObject("checks") ?: JSONObject()
        AdmCard {
            AdmSection("Sunucu yapılandırması", Icons.Default.VerifiedUser)
            listOf(
                "HTTPS adresi" to "publicHttps", "Access token tanımlı" to "tokenPresent",
                "Gönderici kimliği biçimi" to "senderIdValid", "Graph API sürümü biçimi" to "graphVersionValid",
                "Webhook imza anahtarı tanımlı" to "secretPresent", "Webhook doğrulama anahtarı tanımlı" to "verifyTokenPresent",
                "Test telefonu / liste biçimi" to "pilotPhoneValid"
            ).forEach { (title, key) -> WhatsAppCheck(title, checks.optBoolean(key)) }
            Text("Anahtarın tanımlı olması geçerli olduğu anlamına gelmez. Meta ile gerçek bağlantı ayrıca test edilir.", style = MaterialTheme.typography.bodySmall)
        }
        AdmCard {
            AdmSection("Sekreter pilotu", Icons.Default.Person)
            WhatsAppCheck("Pilot anahtarı açık", data.optBoolean("assistantEnabled"))
            WhatsAppCheck("Gerekli ayarlar tamam", data.optBoolean("assistantConfigured"))
            if (data.has("pilotCount")) {
                val count = data.optInt("pilotCount")
                val matched = data.optInt("pilotMatchedCount")
                val consent = data.optInt("pilotConsentCount")
                WhatsAppCheck("Aktif çalışan eşleşmesi: $matched / $count", data.optBoolean("pilotEmployee"))
                WhatsAppCheck("WhatsApp izni: $consent / $count", data.optBoolean("pilotConsent"))
                Text("Yalnızca seçili numaralar ve izin veren etkin çalışanlar cevap alır.", style = MaterialTheme.typography.bodySmall)
            } else {
                WhatsAppCheck("Tek aktif çalışan eşleşti", data.optBoolean("pilotEmployee"))
                WhatsAppCheck("Çalışan WhatsApp izni verdi", data.optBoolean("pilotConsent"))
            }
            if (!data.isNull("pilotLanguage")) Text("Çalışan dili: ${data.optString("pilotLanguage").uppercase()}")
            WhatsAppCheck("Otomatik hatırlatma anahtarı açık", data.optBoolean("remindersEnabled"))
            WhatsAppCheck("Hatırlatma ayarları tamam", data.optBoolean("remindersConfigured"))
        }
        AdmCard {
            AdmSection("Son 24 saat", Icons.Default.History)
            val rows = data.optJSONArray("last24Hours")
            if (rows == null || rows.length() == 0) Text("İşlenen pilot mesajı yok. Meta örnek callback testi gerçek çalışan mesajı sayılmaz.", style = MaterialTheme.typography.bodySmall)
            else for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val title = when (row.optString("state")) {
                    "pending" -> "Cevap sırada"
                    "sending" -> "Gönderim sürüyor"
                    "sent" -> "Meta isteği kabul etti"
                    "uncertain" -> "Sonuç doğrulanamadı"
                    "expired" -> "Süresi doldu"
                    "ignored" -> "İşleme alınmadı"
                    else -> row.optString("state")
                }
                AdmListRow(title, row.optString("latest").replace("T", " ").take(16) + " UTC", Icons.Default.Message, trailing = { Text(row.optInt("count").toString()) })
            }
            Text("Kabul edilen mesaj, telefona teslim edildi demek değildir.", style = MaterialTheme.typography.bodySmall)
        }
        if(data.has("workflowEnabled")) AdmCard {
            AdmSection("Durum bildirimleri", Icons.Default.Notifications)
            WhatsAppCheck("Çalışma durumu gönderimi açık",data.optBoolean("workflowEnabled"))
            WhatsAppCheck("Çalışma durumu şablonu ve bağlantısı",data.optBoolean("workflowConfigured"))
            if (data.has("workReceivedEnabled")) {
                WhatsAppCheck("Çalışma kaydı alındı gönderimi açık",data.optBoolean("workReceivedEnabled"))
                WhatsAppCheck("Çalışma kaydı alındı şablonu ve bağlantısı",data.optBoolean("workReceivedConfigured"))
            }
            if (data.has("weeklyMissingEnabled")) {
                WhatsAppCheck("Haftalık eksik çalışma gönderimi açık", data.optBoolean("weeklyMissingEnabled"))
                WhatsAppCheck("Haftalık eksik çalışma şablonu ve bağlantısı", data.optBoolean("weeklyMissingConfigured"))
            }
            if (data.has("leaveDecisionEnabled")) {
                WhatsAppCheck("İzin kararı gönderimi açık",data.optBoolean("leaveDecisionEnabled"))
                WhatsAppCheck("İzin kararı şablonu ve bağlantısı",data.optBoolean("leaveDecisionConfigured"))
            }
            if (data.has("leaveRequestEnabled")) {
                WhatsAppCheck("Yöneticiye yeni izin talebi gönderimi açık",data.optBoolean("leaveRequestEnabled"))
                WhatsAppCheck("Yeni izin talebi şablonu ve bağlantısı",data.optBoolean("leaveRequestConfigured"))
                WhatsAppCheck("Yönetici hesabı gönderime uygun",data.optBoolean("leaveRequestRecipientReady"))
            }
            if (data.has("correctionRequestEnabled")) {
                WhatsAppCheck("Yöneticiye düzeltme veya iptal talebi gönderimi açık",data.optBoolean("correctionRequestEnabled"))
                WhatsAppCheck("Düzeltme talebi şablonu ve bağlantısı",data.optBoolean("correctionRequestConfigured"))
            }
            if (data.has("signatureReceivedEnabled")) {
                WhatsAppCheck("Yöneticiye yeni müşteri imzası gönderimi açık",data.optBoolean("signatureReceivedEnabled"))
                WhatsAppCheck("İmza alındı şablonu ve bağlantısı",data.optBoolean("signatureReceivedConfigured"))
            }
            if (data.has("managerWorkEnabled")) {
                WhatsAppCheck("Yöneticiye yeni çalışma kaydı gönderimi açık",data.optBoolean("managerWorkEnabled"))
                WhatsAppCheck("Yeni çalışma kaydı şablonu ve bağlantısı",data.optBoolean("managerWorkConfigured"))
            }
            if (data.has("managerMissingEnabled")) {
                WhatsAppCheck("Yöneticiye eksik çalışma uyarısı gönderimi açık",data.optBoolean("managerMissingEnabled"))
                WhatsAppCheck("Eksik çalışma uyarısı şablonu ve bağlantısı",data.optBoolean("managerMissingConfigured"))
            }
            if (data.has("managerSummariesEnabled")) {
                WhatsAppCheck("Yönetici özetleri için sunucu gönderimi",data.optBoolean("managerSummariesEnabled"))
                WhatsAppCheck("Günlük özet şablonu ve bağlantısı",data.optBoolean("managerDailyConfigured"))
                WhatsAppCheck("Haftalık firma özeti şablonu ve bağlantısı",data.optBoolean("managerWeeklyConfigured"))
            }
            val rows=data.optJSONArray("workflowLast24Hours")
            val labels=mapOf("pending" to "Sırada","waiting_setup" to "Şablon bekliyor","dispatching" to "Gönderiliyor",
                "accepted" to "Meta isteği kabul etti","sent" to "Gönderildi","delivered" to "Teslim edildi","read" to "Okundu",
                "failed" to "Başarısız","uncertain" to "Sonuç belirsiz","cancelled" to "İptal edildi","expired" to "Süresi doldu")
            if(rows==null||rows.length()==0) Text("Son 24 saatte durum bildirimi yok.",style=MaterialTheme.typography.bodySmall)
            else for(i in 0 until rows.length()){
                val row=rows.getJSONObject(i)
                AdmListRow(labels[row.optString("state")]?:row.optString("state"),"Son 24 saat",Icons.Default.Message,
                    trailing={Text(row.optInt("count").toString())})
            }
            Text("İzin ve düzeltme açıklamaları yalnızca güvenli portalda görünür.",style=MaterialTheme.typography.bodySmall)
        }
        AdmCard {
            AdmSection("Hatırlatma dilleri", Icons.Default.Language)
            val rows = data.optJSONArray("languages")
            if (rows != null) for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val language = row.optString("code")
                val label = mapOf("tr" to "Türkçe", "nl" to "Hollandaca", "ro" to "Romence", "en" to "İngilizce", "fr" to "Fransızca", "de" to "Almanca", "bg" to "Bulgarca")[language] ?: language
                WhatsAppCheck("$label · ${row.optInt("consentingWorkers")} izinli çalışan", row.optBoolean("templateConfigured"))
                if(row.has("workflowTemplateConfigured")) WhatsAppCheck("$label · durum şablonu",row.optBoolean("workflowTemplateConfigured"))
                if(row.has("workReceivedTemplateConfigured")) WhatsAppCheck("$label · çalışma kaydı alındı şablonu",row.optBoolean("workReceivedTemplateConfigured"))
                if(row.has("weeklyMissingTemplateConfigured")) WhatsAppCheck("$label · haftalık eksik kayıt şablonu",row.optBoolean("weeklyMissingTemplateConfigured"))
                if(row.has("leaveDecisionTemplateConfigured")) WhatsAppCheck("$label · izin kararı şablonu",row.optBoolean("leaveDecisionTemplateConfigured"))
                if(row.has("leaveRequestTemplateConfigured")) WhatsAppCheck("$label · yeni izin talebi şablonu",row.optBoolean("leaveRequestTemplateConfigured"))
                if(row.has("correctionRequestTemplateConfigured")) WhatsAppCheck("$label · düzeltme talebi şablonu",row.optBoolean("correctionRequestTemplateConfigured"))
                if(row.has("signatureReceivedTemplateConfigured")) WhatsAppCheck("$label · imza alındı şablonu",row.optBoolean("signatureReceivedTemplateConfigured"))
                if(row.has("managerWorkTemplateConfigured")) WhatsAppCheck("$label · yeni çalışma kaydı şablonu",row.optBoolean("managerWorkTemplateConfigured"))
                if(row.has("managerMissingTemplateConfigured")) WhatsAppCheck("$label · eksik çalışma uyarısı şablonu",row.optBoolean("managerMissingTemplateConfigured"))
            }
            Text("Yeşil durum yalnızca şablon ayarının tanımlandığını gösterir; Meta onayı panelden kontrol edilir.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
@Composable
private fun WhatsAppCheck(title: String, ok: Boolean) {
    AdmListRow(title, if (ok) "Tanımlı / açık" else "Eksik / kapalı",
        if (ok) Icons.Default.CheckCircle else Icons.Default.Info,
        trailing = { Icon(if (ok) Icons.Default.Check else Icons.Default.RemoveCircleOutline, null, tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) })
}
