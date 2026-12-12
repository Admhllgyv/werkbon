package com.admtechnics.werkbon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

private const val deliveryTestRoute = "/api/admin/whatsapp-delivery-test"
private const val companyMessageRoute = "/api/admin/whatsapp-company-message"
private const val companySenderRoute = "/api/admin/whatsapp-company-sender"

@Composable
internal fun TeamWhatsAppManualActions(connection: TeamConnection?, senderChanged: () -> Unit) {
    var showChat by rememberSaveable { mutableStateOf(false) }
    var showTest by rememberSaveable { mutableStateOf(false) }
    var showSender by rememberSaveable { mutableStateOf(false) }
    val connected = connection != null
    val prompt = "Önce ekip portalına bağlanın"
    AdmCard(padding = 0.dp) {
        AdmListRow("Firma WhatsApp numarası", if (!connected) prompt else "Etkin Meta göndericisini görüntüleyin veya değiştirin",
            Icons.Default.Phone, onClick = ({ showSender = true }).takeIf { connected })
        AdmDivider()
        AdmListRow("Firma numarasından mesaj yaz", if (!connected) prompt else "Çalışana ADM Technics numarasından gönderin",
            Icons.AutoMirrored.Filled.Chat, onClick = ({ showChat = true }).takeIf { connected })
        AdmDivider()
        AdmListRow("Test mesajı gönder", if (!connected) prompt else "Meta ile gerçek teslimatı kontrol edin",
            Icons.AutoMirrored.Filled.Send, onClick = ({ showTest = true }).takeIf { connected })
    }
    if (connection != null) {
        if (showSender) WhatsAppCompanySenderSheet(connection, senderChanged) { showSender = false }
        if (showChat) WhatsAppDeliverySheet(connection, manual = true) { showChat = false }
        if (showTest) WhatsAppDeliverySheet(connection, manual = false) { showTest = false }
    }
}

private data class CompanySender(val id: String, val number: String, val verified: Boolean)

@Composable
private fun WhatsAppCompanySenderSheet(connection: TeamConnection, changed: () -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var senders by remember { mutableStateOf<List<CompanySender>>(emptyList()) }
    var activeId by remember { mutableStateOf("") }
    var candidate by remember { mutableStateOf<CompanySender?>(null) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(connection, reload) {
        loading = true
        issue = ""
        try {
            val result = TeamApi(connection).json(companySenderRoute)
            val rows = result.getJSONArray("senders")
            senders = (0 until rows.length()).map {
                val row = rows.getJSONObject(it)
                CompanySender(row.getString("id"), row.optString("number"), row.optString("status") == "verified")
            }
            activeId = result.optString("activeId")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { issue = e.message ?: "Firma numarası alınamadı." }
        finally { loading = false }
    }
    AdmSheet("Firma WhatsApp numarası", { if (!saving) close() }) {
        if (loading) Text("Meta göndericileri yükleniyor…")
        else if (senders.isEmpty() && issue.isBlank()) Text("Sunucuda firma göndericisi tanımlı değil.")
        if (!loading) senders.forEach { sender ->
            val active = sender.id == activeId
            val verified = sender.verified && sender.number.isNotBlank()
            val status = when {
                active && verified -> "Etkin firma numarası"
                active -> "Etkin gönderici · Meta doğrulanamadı"
                verified -> "Kullanılabilir firma numarası"
                else -> "Meta doğrulanamadı"
            }
            AdmListRow(sender.number.ifBlank { "Meta göndericisi" }, status, Icons.Default.Phone,
                onClick = if (!active && verified && !saving) ({ candidate = sender }) else null)
        }
        if (issue.isNotBlank()) FinanceNotice(issue, true)
        Text("Yeni bir numara Meta’ya kaydedilip sunucuya tanımlandığında burada seçilebilir.",
            style = MaterialTheme.typography.bodySmall)
        AdmAction("Meta numaralarını yenile", { reload++ }, icon = Icons.Default.Refresh, primary = false,
            enabled = !loading && !saving)
    }
    candidate?.let { sender ->
        AdmConfirm("Firma numarasını değiştir",
            "${sender.number} yeni gönderici olacak. Devam eden WhatsApp çalışma konuşmaları eski numarada kapanır.",
            "Numarayı değiştir", {
                candidate = null
                saving = true
                issue = ""
                scope.launch {
                    try {
                        activeId = TeamApi(connection).json(companySenderRoute, "PUT", JSONObject().put("id", sender.id))
                            .getString("activeId")
                        changed()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { issue = e.message ?: "Firma numarası değiştirilemedi." }
                    finally { saving = false }
                }
            }, { candidate = null })
    }
}

private data class PhoneConflict(val id: String,val name: String,val username: String,val closable: Boolean)

private data class DeliveryTestRecipient(val id: String, val name: String, val reason: String)

@Composable
private fun WhatsAppDeliverySheet(connection: TeamConnection, manual: Boolean, close: () -> Unit) {
    val route = if (manual) companyMessageRoute else deliveryTestRoute
    val scope = rememberCoroutineScope()
    var conflicts by remember { mutableStateOf<List<PhoneConflict>>(emptyList()) }
    var closing by remember { mutableStateOf<PhoneConflict?>(null) }
    var recipients by remember { mutableStateOf<List<DeliveryTestRecipient>>(emptyList()) }
    var setupIssue by remember { mutableStateOf("") }
    var senderId by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var recipientId by rememberSaveable { mutableStateOf("") }
    var requestId by rememberSaveable { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var notify by rememberSaveable { mutableStateOf("") }
    var issue by rememberSaveable { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    val selected = recipients.singleOrNull { it.id == recipientId }

    fun displayStatus(result: JSONObject) {
        notify = when (result.optString("state")) {
            "pending" -> "Sunucudan kesin gönderim yanıtı henüz alınmadı."
            "accepted" -> "Meta mesajı kabul etti. Teslimat henüz doğrulanmadı."
            "sent" -> "Meta mesajı gönderdi. Telefon teslimatı henüz doğrulanmadı."
            "delivered" -> "Mesaj telefona teslim edildi."
            "read" -> "Mesaj telefonda okundu."
            "failed" -> "Meta, mesajın telefona teslim edilemediğini bildirdi."
            "rejected" -> (if (manual) "Meta firma mesajını reddetti." else
                "Meta test mesajını reddetti. Test şablonunu ve izinli numaraları kontrol edin.") +
                (result.optInt("code").takeIf { it > 0 }?.let { " Meta hata kodu $it." } ?: "")
            "rate_limited" -> "Meta geçici istek sınırına ulaştı."
            else -> "Gönderimin sonucu belirsiz. WhatsApp’ınızı ve teslimat durumunu kontrol edin."
        }
    }

    LaunchedEffect(connection, reload) {
        loading = true
        issue = ""
        try {
            val response = TeamApi(connection).json(route)
            senderId = response.optString("senderId")
            setupIssue = response.optString("setupIssue")
            val collisions=response.optJSONArray("conflicts")
            conflicts=(0 until (collisions?.length()?:0)).map { i ->
                val row=checkNotNull(collisions).getJSONObject(i)
                PhoneConflict(row.getString("id"),row.getString("name"),row.getString("username"),row.getBoolean("closable"))
            }
            val rows = response.getJSONArray("recipients")
            recipients = (0 until rows.length()).map {
                val row = rows.getJSONObject(it)
                DeliveryTestRecipient(row.getString("id"), row.getString("name"), row.optString("reason"))
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { issue = e.message ?: "Test alıcıları alınamadı." }
        finally { loading = false }
    }

    val sendLabel = if (manual) "Firma mesajını gönder" else "Test mesajı gönder"
    AdmSheet(if (manual) "Firma numarasından mesaj yaz" else "WhatsApp teslimat testi", { if (!sending) close() }) {
        Text(if (manual) "Çalışan son 24 saatte firma numarasına yazdıysa serbest mesaj gönderebilirsiniz."
            else "Seçilen kişiye bir test şablonu gider. Bu işlem günlük özetin saatini değiştirmez.",
            style = MaterialTheme.typography.bodySmall)
        if(setupIssue.isNotBlank())FinanceNotice(setupIssue,true)
        if (loading) Text("Alıcılar yükleniyor…")
        else recipients.forEach { row ->
            val detail = listOf(if(row.id==recipientId) "Seçildi" else "",row.reason).filter{it.isNotBlank()}.joinToString(" · ")
            AdmListRow(row.name, detail.ifBlank{if (manual) "Mesaj gönderebilirsiniz" else "Test alıcısı"},
                Icons.Default.PersonOutline, onClick = {
                    if (!attempted && !sending) recipientId = row.id
                })
        }
        if(conflicts.isNotEmpty()){
            AdmSection("Yönetici telefonunu kullanan diğer hesaplar",Icons.Default.PersonOutline)
            conflicts.forEach { other ->
                AdmListRow(other.name,other.username+if(other.closable)" · Eski veya bağlantısız hesap" else " · Çalışana bağlı",
                    Icons.Default.PersonOutline,onClick=if(other.closable&&!sending)({closing=other}) else null)
            }
        }
        if (manual && !attempted) AdmField("Mesaj", message, { message = it.take(1000) }, multiline = true)
        if (notify.isNotBlank()) FinanceNotice(notify)
        if (issue.isNotBlank()) FinanceNotice(issue, true)
        if ((manual || recipients.isEmpty()) && !loading && !attempted) AdmAction("Alıcıları yenile", { reload++ }, primary = false)
        if (attempted) {
            AdmAction("Teslimi kontrol et", {
                sending = true
                issue = ""
                scope.launch {
                    try {
                        displayStatus(TeamApi(connection).json("$route/$requestId"))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { issue = e.message ?: "Teslimat durumu alınamadı." }
                    finally { sending = false }
                }
            }, icon = Icons.Default.Refresh, enabled = !sending)
            AdmAction(if (manual) "Yeni mesaj" else "Yeni deneme", {
                attempted = false; requestId = ""; issue = ""; notify = ""; message = ""; reload++
            },
                primary = false, enabled = !sending)
        } else {
            AdmAction(sendLabel, { confirm = true }, icon = Icons.AutoMirrored.Filled.Send,
                enabled = !loading && !sending && issue.isBlank() && setupIssue.isBlank() &&
                    selected?.reason == "" && (!manual || (senderId.isNotBlank() && message.isNotBlank())))
        }
    }
    closing?.let { other ->
        AdmConfirm("Eski portal hesabını kapat", other.name+" ("+other.username+") artık giriş yapamayacak. Açık yönetici hesabınız ve kayıt geçmişi korunur.",
            "Hesabı kapat",{
                closing=null
                sending=true
                scope.launch{
                    try{
                        TeamApi(connection).json("$deliveryTestRoute/conflict/"+TeamApi.id(other.id),"PUT",JSONObject())
                        notify="Eski portal hesabı kapatıldı."
                        reload++
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){issue=e.message?:"Eski hesap kapatılamadı."}
                    finally{sending=false}
                }
            },{closing=null},destructive=true)
    }
    if (confirm && selected != null) AdmConfirm(sendLabel,
        if (manual) selected.name + " adlı alıcıya firma numarasından bu mesaj gönderilsin mi?"
        else selected.name + " adlı alıcıya bir WhatsApp test mesajı gönderilsin mi?", "Gönder", {
        confirm = false
        if (requestId.isBlank()) requestId = UUID.randomUUID().toString().replace("-", "")
        val id = requestId
        sending = true
        attempted = true
        issue = ""
        scope.launch {
            try {
                val payload = JSONObject().put("requestId", id).put("recipientId", selected.id)
                if (manual) payload.put("senderId", senderId).put("message", message.trim())
                displayStatus(TeamApi(connection).json(route, "POST", payload))
            } catch (e: CancellationException) { throw e }
            catch (e: TeamApi.HttpFailure) {
                if (e.status in 400..499) { attempted = false; requestId = "" }
                issue = e.message ?: "Test mesajı gönderilemedi."
            } catch (_: Exception) {
                issue = "Sunucunun yanıtı alınamadı. Yeniden göndermeden önce teslimi kontrol edin."
            } finally { sending = false }
        }
    }, { confirm = false })
}
