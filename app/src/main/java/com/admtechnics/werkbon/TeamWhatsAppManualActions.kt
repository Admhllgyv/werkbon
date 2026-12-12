package com.admtechnics.werkbon

import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

private const val deliveryTestRoute = "/api/admin/whatsapp-delivery-test"

@Composable
internal fun TeamWhatsAppManualActions(connection: TeamConnection?, workers: List<Worker>) {
    var showChat by rememberSaveable { mutableStateOf(false) }
    var showTest by rememberSaveable { mutableStateOf(false) }
    AdmCard(padding = 0.dp) {
        AdmListRow("WhatsApp’ta mesaj yaz", "Çalışanı seçip WhatsApp sohbetinde gönderin",
            Icons.Default.Chat, onClick = { showChat = true })
        AdmDivider()
        AdmListRow("Test mesajı gönder", if (connection == null) "Önce ekip portalına bağlanın"
            else "Meta ile gerçek teslimatı kontrol edin", Icons.Default.Send,
            onClick = if(connection!=null) ({ showTest = true }) else null)
    }
    if (showChat) WhatsAppChatSheet(workers) { showChat = false }
    if (showTest && connection != null) WhatsAppDeliveryTestSheet(connection) { showTest = false }
}

@Composable
private fun WhatsAppChatSheet(workers: List<Worker>, close: () -> Unit) {
    val context = LocalContext.current
    val phones = TeamStaffRoster.current(workers).filter { it.profile.phone.matches(Regex("""\+[1-9]\d{7,14}""")) }
    var selectedName by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var openError by remember { mutableStateOf(false) }
    val selected = phones.singleOrNull { it.name == selectedName }
    AdmSheet("WhatsApp’ta mesaj yaz", close) {
        if (phones.isEmpty()) AdmEmpty("Kayıtlı telefon yok", "Çalışan kartından ülke koduyla telefon ekleyin.", Icons.Default.Phone)
        else Picker("Alıcı", selectedName, phones.map { it.name }, { selectedName = it })
        AdmField("Mesaj", message, { message = it.take(1000) }, multiline = true)
        if (openError) FinanceNotice("WhatsApp sohbeti açılamadı.", true)
        AdmAction("WhatsApp sohbetini aç", {
            selected?.let { worker ->
                val uri = Uri.Builder().scheme("https").authority("wa.me").appendPath(worker.profile.phone.drop(1))
                    .appendQueryParameter("text", message.trim()).build()
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    .onSuccess { close() }.onFailure { openError = true }
            }
        }, icon = Icons.Default.Chat, enabled = selected != null)
    }
}

private data class PhoneConflict(val id: String,val name: String,val username: String,val closable: Boolean)

private data class DeliveryTestRecipient(val id: String, val name: String, val reason: String)

@Composable
private fun WhatsAppDeliveryTestSheet(connection: TeamConnection, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var conflicts by remember { mutableStateOf<List<PhoneConflict>>(emptyList()) }
    var closing by remember { mutableStateOf<PhoneConflict?>(null) }
    var recipients by remember { mutableStateOf<List<DeliveryTestRecipient>>(emptyList()) }
    var setupIssue by remember { mutableStateOf("") }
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
            "rejected" -> "Meta test mesajını reddetti. Test şablonunu ve izinli numaraları kontrol edin." +
                (result.optInt("code").takeIf { it > 0 }?.let { " Meta hata kodu $it." } ?: "")
            "rate_limited" -> "Meta geçici istek sınırına ulaştı."
            else -> "Gönderimin sonucu belirsiz. WhatsApp’ınızı ve teslimat durumunu kontrol edin."
        }
    }

    LaunchedEffect(connection, reload) {
        loading = true
        issue = ""
        try {
            val response = TeamApi(connection).json(deliveryTestRoute)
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

    AdmSheet("WhatsApp teslimat testi", { if (!sending) close() }) {
        Text("Seçilen kişiye bir test şablonu gider. Bu işlem günlük özetin saatini değiştirmez.",
            style = MaterialTheme.typography.bodySmall)
        if(setupIssue.isNotBlank())FinanceNotice(setupIssue,true)
        if (loading) Text("Alıcılar yükleniyor…")
        else recipients.forEach { row ->
            val detail = listOf(if(row.id==recipientId) "Seçildi" else "",row.reason).filter{it.isNotBlank()}.joinToString(" · ")
            AdmListRow(row.name, detail.ifBlank{"Test alıcısı"},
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
        if (notify.isNotBlank()) FinanceNotice(notify)
        if (issue.isNotBlank()) FinanceNotice(issue, true)
        if (recipients.isEmpty() && !loading) AdmAction("Alıcıları yenile", { reload++ }, primary = false)
        if (attempted) {
            AdmAction("Teslimi kontrol et", {
                sending = true
                issue = ""
                scope.launch {
                    try {
                        displayStatus(TeamApi(connection).json("$deliveryTestRoute/$requestId"))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { issue = e.message ?: "Teslimat durumu alınamadı." }
                    finally { sending = false }
                }
            }, icon = Icons.Default.Refresh, enabled = !sending)
            AdmAction("Yeni deneme", { attempted = false; requestId = ""; issue = ""; notify = "" },
                primary = false, enabled = !sending)
        } else {
            AdmAction("Test mesajı gönder", { confirm = true }, icon = Icons.Default.Send,
                enabled = !loading && !sending && setupIssue.isBlank() && selected?.reason == "")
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
    if (confirm && selected != null) AdmConfirm("Test mesajı gönder", selected.name + " adlı alıcıya bir WhatsApp test mesajı gönderilsin mi?", "Gönder", {
        confirm = false
        if (requestId.isBlank()) requestId = UUID.randomUUID().toString().replace("-", "")
        val id = requestId
        sending = true
        attempted = true
        issue = ""
        scope.launch {
            try {
                displayStatus(TeamApi(connection).json(deliveryTestRoute, "POST",
                    JSONObject().put("requestId", id).put("recipientId", selected.id)))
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
