package com.admtechnics.werkbon

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.rows(key: String): List<JSONObject> = optJSONArray(key)?.let { array ->
    (0 until array.length()).map { array.getJSONObject(it) }
}.orEmpty()

@Composable
internal fun TeamSettings(state: AppState, initialPage: Int = 0, initialHistory:Boolean=false, focusWorker:String?=null,connectionOnly:Boolean=false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountMode = initialPage == 4
    var connection by remember { mutableStateOf(TeamCredentials.load(ctx)) }
    var url by remember { mutableStateOf(connection?.url.orEmpty()) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(JSONObject()) }
    var drafts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var draftsError by remember { mutableStateOf("") }
    var showNewWork by remember { mutableStateOf(false) }
    var approved by remember { mutableStateOf(JSONObject()) }
    var history by remember { mutableStateOf(JSONObject()) }
    var historyError by remember { mutableStateOf("") }
    var siteUsers by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var workerLinks by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    var showAccountForm by remember { mutableStateOf(false) }
    var newWorker by remember { mutableStateOf(focusWorker.orEmpty()) }
    var newUsername by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(initialPage) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var selectedIsReceipt by remember { mutableStateOf(false) }
    var selectedRequest by remember { mutableStateOf<JSONObject?>(null) }
    var recoverHistory by remember { mutableStateOf(initialHistory) }
    var refresh by remember { mutableStateOf(0) }
    val incomingRevision by TeamForegroundSync.updates.collectAsState()
    var seenIncoming by remember { mutableStateOf(incomingRevision) }
    LaunchedEffect(incomingRevision,busy,selected,selectedRequest,showNewWork) {
        if(!accountMode&&!busy&&selected==null&&selectedRequest==null&&!showNewWork&&seenIncoming!=incomingRevision){
            seenIncoming=incomingRevision
            refresh++
        }
    }

    LaunchedEffect(connection, refresh) {
        val saved = connection ?: return@LaunchedEffect
        busy = true; error = ""
        try {
            val api = TeamApi(saved)
            if (accountMode) {
                if(connectionOnly){
                    val who=api.json("/api/me").getJSONObject("user")
                    require(who.getString("role")=="admin"){"Yönetici oturumu doğrulanamadı."}
                    notice="Yönetici oturumu doğrulandı."
                }else{
                    siteUsers = api.json("/api/admin/users").rows("users")
                    val names=state.workers.map{it.name}
                    TeamWorkerLinks.reconcileVerified(ctx,saved.url,names,siteUsers)
                    workerLinks = TeamWorkerLinks.selection(ctx,saved.url,names)
                }
                return@LaunchedEffect
            }
            if(TeamRestoreGate.paused(ctx))notice=TeamRestoreGate.MESSAGE
            else if(TeamCorrectionSync.resume(ctx,saved))notice="Yarım kalan saat düzeltmesi tamamlandı."
            pending = api.json("/api/admin/pending")
            approved = api.json("/api/admin/export" + if (recoverHistory) "?includeImported=true" else "")
            if(!recoverHistory&&!TeamRestoreGate.paused(ctx)) {
                val automatic=TeamAutomaticWork.reconcile(ctx,saved,pending,approved)
                notice=listOfNotNull(
                    "${automatic.added} çalışma onay gerektirmeden Werkbon'a aktarıldı.".takeIf { automatic.added>0 },
                    "${automatic.recovered} mevcut çalışma için aktarım kontrolü yapıldı.".takeIf { automatic.recovered>0 },
                    "${automatic.unmatched} kayıt için kesin çalışan/proje eşleştirmesi gerekiyor.".takeIf { automatic.unmatched>0 },
                    automatic.warnings.firstOrNull()
                ).joinToString(" ")
                pending=api.json("/api/admin/pending")
                approved=api.json("/api/admin/export")
            }
            try { drafts=api.json("/api/admin/entry-drafts").rows("entries");draftsError="" }
            catch(e:Exception) { drafts=emptyList();draftsError=e.message?:"Taslaklar alınamadı." }
            try { history = api.json("/api/admin/entry-review-history"); historyError = "" }
            catch (e: Exception) { history = JSONObject(); historyError = e.message ?: "Geçmiş alınamadı." }
            if (!recoverHistory&&!TeamRestoreGate.paused(ctx)) {
                val sync = TeamWorkSync.reconcile(ctx, saved, approved)
                if (sync.added > 0) notice = listOf(notice,"${sync.added} önceden onaylanmış çalışma Werkbon'a işlendi.").filter { it.isNotBlank() }.joinToString(" ")
                if (sync.unmatched > 0 || sync.warnings.isNotEmpty()) {
                    notice = listOfNotNull(
                        notice.takeIf { it.isNotBlank() },
                        "${sync.unmatched} kayıt için çalışan/proje eşleştirmesi gerekiyor.".takeIf { sync.unmatched > 0 },
                        sync.warnings.firstOrNull()
                    ).joinToString(" ")
                }
                if (sync.added > 0 || sync.alreadyStored > 0) {
                    approved = api.json("/api/admin/export")
                }
            }
        } catch (e: Exception) { error = e.message ?: "Gelen kayıtlar alınamadı." }
        finally { busy = false }
    }

    if (connection == null && !accountMode) {
        AdmCard {
            AdmEmpty("Ekip bağlantısı gerekli", "Ayarlar → Çalışanlar → Hesaplar ve senkronizasyon bölümünden bağlantıyı kurun.", Icons.Default.Groups)
        }
    } else if (connection == null) {
        AdmCard {
            AdmSection("Ekip bağlantısı", Icons.Default.Groups)
            Text("Eşleşen tamamlanmış saatler otomatik aktarılır. Fişler ve istisnalar ayrı kontrol edilir.")
            Text("Bu bölüm için ekip sunucusu kurulmuş olmalıdır. Bağlantı kurulana kadar mevcut kayıtlarınızı kullanmaya devam edebilirsiniz.", style = MaterialTheme.typography.bodySmall)
            AdmField("Ekip sunucusu", url, { url = it }, icon = Icons.Default.Language, keyboardType = KeyboardType.Uri, placeholder = "https://ekip.firmaniz.be")
            AdmField("Yönetici kullanıcı adı", username, { username = it }, icon = Icons.Default.Person)
            AdmField("Şifre", password, { password = it }, icon = Icons.Default.Lock, secret = true, keyboardType = KeyboardType.Password)
            AdmAction(if (busy) "Bağlanıyor…" else "Güvenli bağlantı kur", {
                scope.launch {
                    busy = true; error = ""
                    try {
                        val session = TeamApi.login(url, username, password)
                        withContext(Dispatchers.IO) { TeamCredentials.save(ctx, session) }
                        password = ""; connection = session
                    } catch (e: Exception) { error = e.message ?: "Bağlantı kurulamadı." }
                    finally { busy = false }
                }
            }, icon = Icons.Default.Link, enabled = !busy && url.isNotBlank() && username.isNotBlank() && password.isNotEmpty())
        }
    } else {
        AdmCard {
            AdmSection("${connection?.name.orEmpty()} · Yönetici", Icons.Default.VerifiedUser)
            if(connectionOnly)Text("Bu ekran yalnız portal bağlantısı ve yönetici oturumunu kontrol eder. Toplu aktarım ayrı Senkronizasyon bölümündedir.",style=MaterialTheme.typography.bodySmall)
            Text(connection?.url.orEmpty(), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AdmAction("Yenile", { refresh++ }, Modifier.weight(1f), Icons.Default.Refresh, primary = false, enabled = !busy)
                AdmAction("Ekip sayfası", {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(connection!!.url))) }
                        .onFailure { error = "Tarayıcı açılamadı." }
                }, Modifier.weight(1f), Icons.Default.OpenInBrowser, primary = false)
            }
            if (accountMode&&!connectionOnly) {
            Text("APK tek yönetim merkezidir. Çalışan hesaplarıyla bir kez eşleştir, ardından tüm proje ve haftalık kayıtlarını siteye gönder.", style = MaterialTheme.typography.bodySmall)
            for (worker in state.workers.filter{it.profile.active&&(focusWorker==null||it.name==focusWorker)}) {
                val assigned = workerLinks[worker.name].orEmpty()
                val choices = siteUsers.filter { u->(u.optBoolean("active",true)||u.optString("id")==assigned)&&
                    (u.optString("apkSourceWorker").isBlank()||u.optString("apkSourceWorker")==worker.name)&&
                    (u.optString("role")=="employee"||WorkerPay.kind(worker,java.time.LocalDate.now())==WorkerPayKind.OWNER||u.optString("id")==assigned)&&
                    workerLinks.none{(name,id)->name!=worker.name&&id==u.optString("id")} }
                val display = choices.firstOrNull { it.optString("id") == assigned }?.optString("name")
                    ?: "Site hesabını seç"
                val options = listOf("Site hesabını seç") + choices.map {
                    it.optString("name") + " (" + it.optString("username") + ")"
                }
                Picker(worker.name + " · " + WorkerPay.kind(worker,java.time.LocalDate.now()).label, display.let {
                    if (assigned.isBlank()) "Site hesabını seç"
                    else choices.firstOrNull { u -> u.optString("id") == assigned }?.let { u ->
                        u.optString("name") + " (" + u.optString("username") + ")"
                    } ?: "Site hesabını seç"
                }, options, { picked ->
                    val linked = choices.firstOrNull { u ->
                        u.optString("name") + " (" + u.optString("username") + ")" == picked
                    }?.optString("id").orEmpty()
                    if (!busy) connection?.let { session ->
                        val next = workerLinks + (worker.name to linked)
                        try {
                            TeamWorkerLinks.saveDraft(ctx,session.url,next)
                            workerLinks = next; error = ""; notice = ""
                        } catch (e: Exception) { error = e.message ?: "Hesap seçimi kaydedilemedi." }
                    }
                })
            }
            TextButton(onClick = { showAccountForm = !showAccountForm }, enabled = !busy) {
                Text(if (showAccountForm) "Yeni hesap formunu kapat" else "Yeni çalışan hesabı oluştur (APK)")
            }
            if (showAccountForm) {
                Picker("Werkbon çalışanı", newWorker, state.workers.filter{it.profile.active&&(focusWorker==null||it.name==focusWorker)&&workerLinks[it.name].orEmpty().isBlank()}.map { it.name }, { newWorker = it })
                AdmField("Çalışan kullanıcı adı", newUsername, { newUsername = it },
                    icon = Icons.Default.Person, placeholder = "Örnek: yusuf")
                AdmField("İlk giriş şifresi (en az 12 karakter)", newPassword, { newPassword = it },
                    icon = Icons.Default.Lock, secret = true, keyboardType = KeyboardType.Password)
                AdmAction(if (busy) "Hesap oluşturuluyor…" else "Çalışana site hesabı oluştur", {
                    val active = connection ?: return@AdmAction
                    scope.launch {
                        busy = true; error = ""
                        try {
                            val worker = state.workers.singleOrNull { it.name == newWorker }
                                ?: throw IllegalArgumentException("Önce çalışanı seçin.")
                            require(worker.profile.active&&workerLinks[worker.name].orEmpty().isBlank()&&siteUsers.none{it.optString("apkSourceWorker")==worker.name}){"Çalışanın mevcut bağlantısını kullanın; ikinci hesap oluşturmayın."}
                            require(newUsername.matches(Regex("[A-Za-z0-9._-]{2,64}"))) {
                                "Kullanıcı adı en az 2 karakter olmalı; yalnızca harf, rakam, nokta, alt çizgi veya tire kullanılabilir."
                            }
                            require(newPassword.length >= 12) { "Şifre en az 12 karakter olmalı." }
                            require(siteUsers.none { it.optString("username").equals(newUsername, true) }) {
                                "Bu kullanıcı adı zaten kayıtlı. Yeni hesap açmak yerine listeden eşleştirin."
                            }
                            val response = TeamApi(active).json("/api/admin/users", "POST",
                                JSONObject().put("username", newUsername.trim())
                                    .put("name", worker.name).put("password", newPassword)
                                    .put("role", "employee").put("phone", "").put("projectIds", JSONArray())
                                    .put("workDays", JSONArray().apply { for (day in 0..5) put(day) }))
                            val createdId = response.getJSONObject("user").getString("id")
                            val next = workerLinks + (worker.name to createdId)
                            TeamWorkerLinks.saveDraft(ctx,active.url,next)
                            workerLinks = next
                            newPassword = ""; newUsername = ""; newWorker = ""; showAccountForm = false
                            notice = "Çalışan hesabı oluşturuldu ve Werkbon çalışanına bağlandı. Senkronizasyon ile projeleri ve ücretleri gönderin."
                            refresh++
                        } catch (e: Exception) { error = e.message ?: "Çalışan hesabı oluşturulamadı." }
                        finally { busy = false }
                    }
                }, icon = Icons.Default.PersonAdd, enabled = !busy && newWorker.isNotBlank() &&
                    newUsername.isNotBlank() && newPassword.length >= 12)
            }
            if(focusWorker!=null){
                val chosen=workerLinks[focusWorker].orEmpty()
                val candidate=siteUsers.singleOrNull{it.optString("id")==chosen}
                var confirmBinding by remember{mutableStateOf(false)}
                AdmAction("Yalnız bu hesabı bağla",{confirmBinding=true},icon=Icons.Default.Link,enabled=!busy&&chosen.isNotBlank()&&candidate!=null)
                Text("Bu işlem yalnız hesap eşleşmesini ve saatlik ücreti doğrular. Toplu çalışma aktarımı genel senkronizasyon ekranından ayrı yapılır.",style=MaterialTheme.typography.bodySmall)
                if(confirmBinding)AlertDialog(onDismissRequest={confirmBinding=false},title={Text("Web hesabını doğrula")},
                    text={Text(focusWorker+" → "+candidate?.optString("username").orEmpty()+"\n\nProje ve çalışma geçmişi gönderilmez.")},
                    confirmButton={TextButton(onClick={
                        confirmBinding=false
                        val active=connection
                        if(active!=null)scope.launch{
                            busy=true;error="";notice=""
                            try{TeamCatalogSync.bindForManagement(ctx,active,focusWorker,chosen);notice="Hesap doğrulandı. Çalışan kartına dönebilirsiniz.";refresh++}
                            catch(e:kotlinx.coroutines.CancellationException){throw e}
                            catch(e:Exception){error=e.message?:"Hesap doğrulanamadı."}
                            finally{busy=false}
                        }
                    }){Text("Hesabı bağla")}},dismissButton={TextButton(onClick={confirmBinding=false}){Text("Vazgeç")}})
            }else{
            val paused=TeamRestoreGate.paused(ctx)
            var restoreReview by remember{mutableStateOf(false)}
            fun synchronize(approveRestoredSnapshot:Boolean){
                val active = connection ?: return
                scope.launch {
                    busy = true; error = ""; notice = ""
                    try {
                        val snapshot = state.workers.associate { it.name to workerLinks[it.name].orEmpty() }
                        val answer = withContext(Dispatchers.IO) {
                            TeamWorkerLinks.saveDraft(ctx,active.url,snapshot)
                            TeamCatalogSync.synchronizeSelected(ctx,active,snapshot,approveRestoredSnapshot=approveRestoredSnapshot)
                        }
                        notice = "${answer.optInt("workers")} çalışan, ${answer.optInt("projects")} proje ve ${answer.optInt("work")} çalışma kaydı siteye eşitlendi."
                        refresh++
                    } catch (e: Exception) { error = e.message ?: "Site eşitleme başarısız." }
                    finally { busy = false }
                }
            }
            if(paused)FinanceNotice(TeamRestoreGate.MESSAGE,true)
            AdmAction(if(busy)"Site eşitleniyor…" else "Projeleri ve saatleri siteye eşitle",{
                if(paused)restoreReview=true else synchronize(false)
            },icon=Icons.Default.Sync,enabled=!busy&&siteUsers.isNotEmpty())
            if(restoreReview)AlertDialog(onDismissRequest={restoreReview=false},title={Text("Geri yükleme sonrası eşitleme")},
                text={Text("Telefon yedeği eski olabilir. Tam eşitleme sunucudaki APK çalışma kopyasını ve proje durumlarını değiştirebilir. Telefon ve portal kayıtlarını karşılaştırdınız, sunucu yedeğiniz mevcut ve telefondaki kayıtların esas alınmasını istiyor musunuz?")},
                confirmButton={TextButton(onClick={restoreReview=false;synchronize(true)}){Text("Kontrol ettim, eşitle")}},dismissButton={TextButton(onClick={restoreReview=false}){Text("Vazgeç")}})
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            if (connection?.let { TeamWorkerLinks.hasDraft(ctx,it.url) } == true)
                Text("Hesap seçimleri telefonda saklandı. Site eşitlemesi henüz tamamlanmadı; seçimlerinizi tekrar yapmanız gerekmez.", style = MaterialTheme.typography.bodySmall)
            Text("Eşitleme mevcut çalışmaları telefondan silmez. Başarılı aktarım bildirimini görmeden ekrandan çıkmayın. Yanlış hesap seçmemek için çalışanları kontrol edin.", style = MaterialTheme.typography.bodySmall)
            }
            if (!accountMode) {
                if(TeamRestoreGate.paused(ctx)){
                    FinanceNotice(TeamRestoreGate.MESSAGE,true)
                    if(runCatching{TeamCorrectionSync.pending(ctx)}.getOrDefault(false))AdmAction("Yarım kalan düzeltmeyi kontrol et",{
                        val active=connection
                        if(active!=null)scope.launch{
                            busy=true;error=""
                            try{if(TeamCorrectionSync.resume(ctx,active))notice="Yarım kalan düzeltme doğrulandı.";refresh++}
                            catch(e:kotlinx.coroutines.CancellationException){throw e}
                            catch(e:Exception){error=e.message?:"Düzeltme doğrulanamadı."}
                            finally{busy=false}
                        }
                    },icon=Icons.Default.Restore,primary=false,enabled=!busy)
                }
                // Fixed grid tracks instead of content-width chips: selection never shifts the other filters.
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdmAction("Bekleyen", { page = 0 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 0)
                    AdmAction("Aktarım", { page = 1 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 1)
                    AdmAction("Eksikler", { page = 2 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 2)
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdmAction("İzin talepleri", { page = 3 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 3)
                    AdmAction("İade / iptal", { page = 5 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 5)
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (accountMode) {
            if(focusWorker==null&&!connectionOnly)AdmCard {
                AdmSection("Çalışan web hesapları", Icons.Default.PersonOutline)
                Text("Telefon, dil, çalışma günleri, müşteri erişimleri ve hesap durumunu yönetin. WhatsApp izni çalışanın kendi profilinden verilir.", style = MaterialTheme.typography.bodySmall)
                var showTimewaxAccess by remember { mutableStateOf(false) }
                AdmListRow("Timewax erişimleri", "Kişi bazında salt okunur planlama", Icons.Default.CalendarToday, onClick = { if (!busy && connection!=null) showTimewaxAccess=true })
                val employees=siteUsers.filter{it.optString("role")=="employee"}
                if(employees.isEmpty()&&!busy)AdmEmpty("Henüz çalışan hesabı yok","Yukarıdaki formdan web hesabı oluşturabilirsiniz.",Icons.Default.PersonAdd)
                if(employees.any{it.optString("apkSourceWorker").isNotBlank()})Text("Bağlı çalışan hesaplarını ilgili çalışan kartından düzenleyin.",style=MaterialTheme.typography.bodySmall)
                employees.filter{u->u.optString("apkSourceWorker").isNotBlank()&&state.workers.none{it.name==u.optString("apkSourceWorker")}}.forEach{u->
                    FinanceNotice(u.optString("name")+": Bağlı yerel çalışan bulunamadı. Mevcut sunucu hesabı korunuyor; eşleşmeyi kontrol edin.",true)
                }
                var editingUser by remember { mutableStateOf<String?>(null) }
                var accessUser by remember { mutableStateOf<String?>(null) }
                siteUsers.filter { it.optString("role") == "employee"&&it.optString("apkSourceWorker").isBlank() }.forEach { user ->
                    val id = user.optString("id")
                    val phone = user.optString("phone")
                    AdmListRow(user.optString("name"),
                        "${if (user.optBoolean("active")) "Etkin" else "Kapalı"} · ${phone.ifBlank { "Telefon yok" }} · ${user.optString("preferredLanguage", "tr").uppercase()}",
                        Icons.Default.PersonOutline, onClick = { if (!busy) editingUser = id })
                    AdmListRow("Müşteri erişimleri", user.optString("name"), Icons.Default.Business,
                        onClick = { if (!busy) accessUser = id })
                    AdmDivider()
                }
                val editing = siteUsers.firstOrNull { it.optString("id") == editingUser }
                val activeConnection = connection
                if(showTimewaxAccess&&activeConnection!=null)TeamTimewaxAccessEditor(activeConnection,{showTimewaxAccess=false},{message->showTimewaxAccess=false;notice=message;refresh++})
                if (editing != null && activeConnection != null) TeamWorkerAccountEditor(
                    activeConnection, editing, siteUsers, { editingUser = null },
                    { message -> editingUser = null; notice = message; refresh++ })
                val access=siteUsers.firstOrNull { it.optString("id")==accessUser }
                if(access!=null&&activeConnection!=null)TeamCustomerAccessEditor(
                    activeConnection,access,{accessUser=null},
                    {message->accessUser=null;notice=message;refresh++})
            }
        } else if (page == 3) {
            connection?.let { TeamLeavePanel(it, refresh) { message -> notice = message; refresh++ } }
        } else if (page != 2) {
            val response = when(page) { 0 -> pending; 5 -> history; else -> approved }
            if (page == 5 && historyError.isNotBlank()) Text(historyError, color = MaterialTheme.colorScheme.error)
            if (page == 5) connection?.let { active ->
                StaffCorrectionRequests(active,pending.rows("correctionRequests"), onTarget = { record, receipt ->
                    selected = record
                    selectedIsReceipt = receipt
                }) { notice = it; refresh++ }
            }
            val entries = response.rows("entries") + if(page==0) drafts else emptyList()
            if(page==0){
                AdmAction("Çalışma ekle",{showNewWork=true},icon=Icons.Default.Add,enabled=!busy)
                if(draftsError.isNotBlank())Text(draftsError,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            }
            val receipts = response.rows("receipts")
            val unmapped = response.rows("unmapped")
            if(unmapped.isNotEmpty()) {
                AdmSection(if(page==5) "İptal edilen WhatsApp kayıtları" else "WhatsApp · Proje eşleştirme",Icons.Default.Chat)
                unmapped.forEach { row ->
                    AdmCard(padding=0.dp) {
                        val status=when(row.optString("status")){"open"->"Bitiş bekleniyor";"cancelled"->"İptal";else->"Proje seçin"}
                        AdmListRow(row.optString("workerName")+" · "+row.optString("workDate"),
                            row.optString("city")+" · "+row.optString("company")+"\n"+row.optString("start")+"–"+(if(row.isNull("end")) "…" else row.optString("end"))+" · "+status,
                            Icons.Default.Chat,onClick={selectedRequest=row})
                    }
                }
            }
            if (entries.isEmpty() && receipts.isEmpty() && unmapped.isEmpty() && !busy) AdmCard {
                AdmEmpty(when(page) { 0 -> "Bekleyen kayıt yok"; 5 -> "İade veya iptal yok"; else -> "Aktarılacak kayıt yok" }, "Yeni bir kayıt geldiğinde burada göreceksiniz.", Icons.Default.TaskAlt)
            }
            entries.forEach { row ->
                AdmCard(padding = 0.dp) {
                    AdmListRow(row.optString("workerName", "Çalışan") + " · " + row.optString("workDate"),
                        "${row.optString("projectCity")} · ${row.optString("projectCode")} ${row.optString("projectName")}\n${row.optString("start")}–${row.optString("end")} · ${row.optInt("breakMinutes")} dk mola",
                        Icons.Default.Schedule, onClick = { selected = row; selectedIsReceipt = false })
                    if(page==0&&row.optString("status")=="draft") Text("Taslak · Çalışan henüz göndermedi",modifier=Modifier.padding(horizontal=12.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
                    if(row.optBoolean("automaticImport"))Text(if(row.optString("status")=="imported")"Otomatik aktarıldı" else "Aktarım tamamlanamadı · kontrol edin",modifier=Modifier.padding(horizontal=12.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
                    if (page == 5) Text((if (row.optString("status") == "cancelled") "İptal edildi" else "Düzeltme istendi") +
                        " · " + row.optString("rejectionReason"), modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            receipts.forEach { row ->
                AdmCard(padding = 0.dp) {
                    AdmListRow("Fiş · ${row.optString("receiptDate")}",
                        "${if (row.isNull("amount")) "Tutar okunamadı" else money(row.optDouble("amount"))} · ${row.optString("category")} · ${row.optString("workerName", "")}",
                        Icons.Default.ReceiptLong, onClick = { selected = row; selectedIsReceipt = true })
                }
            }
            if (page == 1) TextButton(onClick = { recoverHistory = !recoverHistory; refresh++ }, enabled = !busy) {
                Text(if (recoverHistory) "Yalnızca aktarılacakları göster" else "Aktarılan kayıtları düzenle / geçmişi göster")
            }
        } else {
            val alerts = pending.rows("alerts")
            if (alerts.isEmpty()) AdmCard { AdmEmpty("Eksik kayıt uyarısı yok", "Yanıtlanmayan hatırlatmalar bu bölümde görünür.", Icons.Default.NotificationsNone) }
            connection?.let { active -> alerts.forEach { alert ->
                key(alert.getString("id")) { MissingWorkAlertCard(active,alert) { notice = "Uyarı kapatıldı."; refresh++ } }
            } }
            Text("Arama düğmesi telefonun arama ekranını açar. Sistem kendi kendine arama başlatmaz.", style = MaterialTheme.typography.bodySmall)
        }
        if (accountMode) TextButton(onClick = {
            val old = connection
            scope.launch { runCatching { if (old != null) TeamApi(old).json("/api/logout", "POST", JSONObject()) } }
            TeamCredentials.clear(ctx); connection = null; pending = JSONObject(); approved = JSONObject(); notice = ""
        }, enabled = !busy) { Text("Ekip bağlantısından çıkış yap") }
    }
    if (connection == null || !accountMode || connectionOnly) {
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
    }

    val record = selected
    val session = connection
    if(showNewWork&&session!=null) TeamNewWorkSheet(session,{showNewWork=false},{message->
        showNewWork=false;notice=message;refresh++
    })
    val request = selectedRequest
    if(request!=null&&session!=null) TeamWhatsAppProjectReview(session,request,{selectedRequest=null},{message->
        selectedRequest=null;notice=message;refresh++
    })
    if (record != null && session != null) {
        val done: (String) -> Unit = { message -> selected = null; notice = message; refresh++ }
        if (!selectedIsReceipt && record.optString("status") in setOf("draft", "submitted", "rejected", "cancelled", "imported"))
            TeamPendingWorkReview(state, session, record, { selected = null }, done)
        else TeamReviewSheet(state, session, record, selectedIsReceipt, onDismiss = { selected = null }, onDone = done)
    }
}

@Composable
private fun TeamReviewSheet(state: AppState, session: TeamConnection, record: JSONObject, isReceipt: Boolean,
                            onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val id = record.getString("id")
    var workerName by remember(id) { mutableStateOf(TeamWorkSync.worker(ctx, session, record, state)?.name.orEmpty()) }
    val projects = state.projects.sortedBy { projectCity(it).lowercase() }
    val labels = projects.map { "${projectCity(it)} · ${it.code} — ${it.name} · ${it.customerName}" }
    var projectLabel by remember(id) { mutableStateOf(TeamWorkSync.project(ctx, session, record, state)?.let { labels[projects.indexOf(it)] }.orEmpty()) }
    var category by remember(id) { mutableStateOf(record.optString("category").takeIf { it in state.categories }.orEmpty()) }
    var reason by remember(id) { mutableStateOf("") }
    var error by remember(id) { mutableStateOf("") }
    var busy by remember(id) { mutableStateOf(false) }
    var imageBytes by remember(id) { mutableStateOf<ByteArray?>(null) }
    var loadedImageError by remember(id) { mutableStateOf("") }
    val approved = record.optString("status") in setOf("approved", "imported")
    LaunchedEffect(id) {
        if (isReceipt) try { imageBytes = TeamApi(session).image(id) }
        catch (e: Exception) { loadedImageError = e.message ?: "Fiş görseli alınamadı." }
    }
    AdmSheet(if (isReceipt) "Fiş kontrolü" else "Çalışma kontrolü", onDismiss,
        if (record.optBoolean("automaticImport")) "Otomatik aktarım · kaynak kontrolü" else if (approved) "Onaylı · Werkbon eşleştirmesi" else "Henüz ana kayıtlara işlenmedi") {
        if (isReceipt) {
            val bitmap = remember(imageBytes) { imageBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
            if (bitmap != null) Image(bitmap.asImageBitmap(), "Gönderilen fiş", Modifier.fillMaxWidth().heightIn(max = 300.dp))
            Text("${record.optString("receiptDate")} · ${money(record.optDouble("amount", 0.0))}", style = MaterialTheme.typography.titleMedium)
            if (!record.optBoolean("confirmed")) Text("Tutar ve tarih henüz doğrulanmamış. Ekip sayfasında tamamlayın.", color = MaterialTheme.colorScheme.error)
            if (loadedImageError.isNotBlank()) Text(loadedImageError, color = MaterialTheme.colorScheme.error)
        } else {
            Text("${record.optString("workerName")} · ${record.optString("workDate")}", style = MaterialTheme.typography.titleMedium)
            Text("${record.optString("projectCity")} · ${record.optString("projectCode")} ${record.optString("projectName")}")
            Text("${record.optString("start")}–${record.optString("end")} · ${record.optInt("breakMinutes")} dakika mola")
            if (record.optString("note").isNotBlank()) Text(record.getString("note"))
        }
        if (approved) {
            if (!isReceipt) Picker("Werkbon çalışanı", workerName, state.workers.map { it.name }, { workerName = it })
            Picker("Werkbon projesi", projectLabel, labels, { projectLabel = it })
            if (isReceipt) Picker("Gider kategorisi", category, state.categories, { category = it })
            AdmAction(if (busy) "İşleniyor…" else "Werkbon'a işle", {
                scope.launch {
                    busy = true; error = ""
                    try {
                        val project = projects.getOrNull(labels.indexOf(projectLabel)) ?: throw IllegalArgumentException("Yerel projeyi seçin.")
                        if(!isReceipt&&record.optBoolean("automaticImport")) {
                            val result=TeamAutomaticWork.recoverExplicit(ctx,session,record,workerName,project)
                            onDone(if(result.added) "${result.weekKey}: çalışma Werkbon'a aktarıldı." else "Mevcut çalışma doğrulandı; tekrar eklenmedi.")
                            return@launch
                        }
                        val result = withContext(Dispatchers.IO) {
                            if (isReceipt) TeamImport.receipt(ctx, record, project, category, imageBytes ?: throw IllegalArgumentException("Fiş fotoğrafı alınmadan aktarım yapılamaz."))
                            else TeamImport.work(ctx, record, state.workers.singleOrNull { it.name == workerName } ?: throw IllegalArgumentException("Çalışanı seçin."), project).also {
                                TeamWorkSync.remember(ctx, session, record, state.workers.singleOrNull { w -> w.name == workerName }, project)
                            }
                        }
                        try {
                            TeamApi(session).acknowledge(if (isReceipt) null else id, if (isReceipt) id else null)
                            onDone(if (result.added) "${result.weekKey}: kayıt Werkbon'a işlendi." else "Kayıt zaten vardı; tekrar eklenmedi.")
                        } catch (_: Exception) {
                            onDone("Kayıt telefona işlendi. Sunucuya alındı bilgisi ulaşmadı; yeniden aktarmak güvenlidir ve ikinci satır oluşturmaz.")
                        }
                    } catch (e: Exception) { error = e.message ?: "Aktarım tamamlanamadı." }
                    finally { busy = false }
                }
            }, icon = Icons.Default.Download, enabled = !busy && projectLabel.isNotBlank() && (if (isReceipt) category.isNotBlank() && imageBytes != null else workerName.isNotBlank()))
        } else {
            AdmAction(if (busy) "Kaydediliyor…" else "Kaydı onayla", {
                scope.launch {
                    busy = true; error = ""
                    try {
                        val endpoint = if (isReceipt) "receipts" else "entries"
                        val response = TeamApi(session).json("/api/admin/$endpoint/${TeamApi.id(id)}/approve", "POST", JSONObject().put("revision", record.optInt("revision", 1)))
                        if (isReceipt) {
                            onDone("Fiş onaylandı. Onaylı bölümünden fiş fotoğrafını kontrol ederek Werkbon'a alın.")
                        } else {
                            val approvedRow = response.getJSONObject("entry")
                            val binding=TeamAutomaticWork.resolve(ctx,session,approvedRow,Store.load(ctx),TeamCatalogSync.projectBindings(TeamApi(session)))
                            val resolvedWorker=binding?.worker;val resolvedProject=binding?.project
                            if (resolvedWorker != null && resolvedProject != null) {
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        val latest=TeamAutomaticWork.resolve(ctx,session,approvedRow,Store.load(ctx),TeamCatalogSync.projectBindings(TeamApi(session)))
                                        check(latest==binding){"Çalışan veya proje bağlantısı değişti."}
                                        TeamImport.work(ctx,approvedRow,resolvedWorker,resolvedProject,requireExistingMatches=true)
                                    }
                                    try {
                                        TeamApi(session).acknowledge(entryId = id)
                                        onDone(if (result.added) "Kayıt onaylandı ve Werkbon'a işlendi." else "Kayıt onaylandı. Werkbon'da zaten bulunuyor.")
                                    } catch (_: Exception) {
                                        onDone("Saatler Werkbon'a işlendi; sunucu aktarım işareti güncellenemedi. Tekrar aktarmak ikinci kayıt oluşturmaz.")
                                    }
                                } catch (e: Exception) {
                                    onDone("Kayıt onaylandı ancak Werkbon'a aktarılamadı: ${e.message ?: "Yerel kayıtları kontrol edin."}. Onaylı bölümünden tekrar deneyin.")
                                }
                            } else {
                                onDone("Kayıt onaylandı. Çalışan veya proje eşleşmesi belirsiz; Onaylı bölümünde bir kez eşleştirin.")
                            }
                        }
                    } catch (e: Exception) { error = e.message ?: "Onay kaydedilemedi." }
                    finally { busy = false }
                }
            }, icon = Icons.Default.Check, enabled = !busy && (!isReceipt || (record.optBoolean("confirmed") && imageBytes != null)))
            if (!isReceipt) {
                Text("Çalışana geri göndermek için önce düzeltme açıklaması yazın.", style = MaterialTheme.typography.bodySmall)
                AdmField("Düzeltme açıklaması", reason, { reason = it }, multiline = true, placeholder = "Örneğin: çıkış saatini kontrol eder misin?")
                AdmAction("Çalışana geri gönder", {
                    scope.launch {
                        busy = true; error = ""
                        try {
                            TeamApi(session).json("/api/admin/entries/${TeamApi.id(id)}/reject", "POST", JSONObject().put("revision", record.optInt("revision", 1)).put("reason", reason.trim()))
                            onDone("Kayıt açıklamanızla çalışana geri gönderildi.")
                        } catch (e: Exception) { error = e.message ?: "Düzeltme isteği kaydedilemedi." }
                        finally { busy = false }
                    }
                }, icon = Icons.Default.Edit, primary = false, enabled = !busy && reason.isNotBlank())
            }
        }
        TextButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.url))) }.onFailure { error = "Tarayıcı açılamadı." } }) {
            Text("Ayrıntıları ekip sayfasında düzenle")
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

/** APK is the approval authority for employee leave. Revision prevents stale decisions. */
@Composable
internal fun LinkedLeaveSheet(link: ManagerAppLink, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val connection = remember(link) { TeamCredentials.load(context) }
    var notice by remember { mutableStateOf("") }
    AdmSheet("İzin talebi", onDismiss, "Werkbon · Ekip") {
        when {
            connection == null -> Text("Talebi açmak için Werkbon’da yönetici hesabınıza bağlanın.")
            !link.matchesPortal(connection.url) -> Text("Bu bağlantı kayıtlı Ekip sunucunuza ait değil.")
            else -> TeamLeavePanel(connection, 0, targetId = link.requestId) { notice = it }
        }
        if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun LinkedCorrectionSheet(state: AppState, link: ManagerAppLink, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val connection = remember(link) { TeamCredentials.load(context) }
    val verified = connection?.takeIf { link.matchesPortal(it.url) }
    var request by remember(link) { mutableStateOf<JSONObject?>(null) }
    var record by remember(link) { mutableStateOf<JSONObject?>(null) }
    var isReceipt by remember(link) { mutableStateOf(false) }
    var message by remember(link) { mutableStateOf("") }
    var error by remember(link) { mutableStateOf("") }
    LaunchedEffect(verified,link) {
        if (verified == null) return@LaunchedEffect
        try {
            request = TeamApi(verified).json("/api/admin/correction-requests/${TeamApi.id(link.requestId)}")
                .getJSONObject("request").also { require(it.getString("id") == link.requestId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Düzeltme talebi alınamadı."
        }
    }
    val selected = record
    if (verified != null && selected != null) {
        val done = { result: String -> record = null; message = result }
        if (!isReceipt && selected.optString("status") in setOf("draft", "submitted", "rejected", "cancelled", "imported"))
            TeamPendingWorkReview(state,verified,selected,{ record = null },done)
        else TeamReviewSheet(state,verified,selected,isReceipt,{ record = null },done)
    } else AdmSheet("Düzeltme veya iptal talebi", onDismiss, "Werkbon · Ekip") {
        when {
            connection == null -> Text("Talebi açmak için Werkbon’da yönetici hesabınıza bağlanın.")
            verified == null -> Text("Bu bağlantı kayıtlı Ekip sunucunuza ait değil.")
            error.isNotBlank() -> Text(error,color = MaterialTheme.colorScheme.error)
            request != null -> StaffCorrectionRequests(verified,listOfNotNull(request), onTarget = { item, receipt ->
                record = item
                isReceipt = receipt
            }) { result -> request = null; message = result }
            message.isBlank() -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (message.isNotBlank()) Text(message,color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun LinkedPendingWorkSheet(state: AppState, link: ManagerAppLink, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val connection = remember(link) { TeamCredentials.load(context) }
    val verified = connection?.takeIf { link.matchesPortal(it.url) }
    var pending by remember(link) { mutableStateOf<JSONObject?>(null) }
    var message by remember(link) { mutableStateOf("") }
    var error by remember(link) { mutableStateOf("") }
    LaunchedEffect(verified,link) {
        if (verified == null) return@LaunchedEffect
        try {
            pending = TeamApi(verified).json("/api/admin/entries/${TeamApi.id(link.requestId)}")
                .getJSONObject("entry").also { require(it.getString("id") == link.requestId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Çalışma kaydı alınamadı."
        }
    }
    val record=pending
    if (verified != null && record != null) {
        TeamPendingWorkReview(state,verified,record,onDismiss) { result ->
            pending=null
            message=result
        }
    } else AdmSheet("Yeni çalışma kaydı",onDismiss,"Werkbon · Ekip") {
        when {
            connection == null -> Text("Kaydı açmak için Werkbon’da yönetici hesabınıza bağlanın.")
            verified == null -> Text("Bu bağlantı kayıtlı Ekip sunucunuza ait değil.")
            error.isNotBlank() -> Text(error,color=MaterialTheme.colorScheme.error)
            message.isNotBlank() -> Text(message,color=MaterialTheme.colorScheme.primary)
            else -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun LinkedMissingWorkSheet(link: ManagerAppLink, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val connection = remember(link) { TeamCredentials.load(context) }
    val verified = connection?.takeIf { link.matchesPortal(it.url) }
    var alert by remember(link) { mutableStateOf<JSONObject?>(null) }
    var error by remember(link) { mutableStateOf("") }
    LaunchedEffect(verified,link) {
        if (verified == null) return@LaunchedEffect
        try {
            alert = TeamApi(verified).json("/api/admin/reminders/${TeamApi.id(link.requestId)}/alert")
                .getJSONObject("alert").also { require(it.getString("id") == link.requestId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "Eksik çalışma uyarısı alınamadı."
        }
    }
    AdmSheet("Eksik çalışma kaydı",onDismiss,"Werkbon · Ekip") {
        val record=alert
        when {
            connection == null -> Text("Uyarıyı açmak için Werkbon’da yönetici hesabınıza bağlanın.")
            verified == null -> Text("Bu bağlantı kayıtlı Ekip sunucunuza ait değil.")
            error.isNotBlank() -> Text(error,color=MaterialTheme.colorScheme.error)
            record == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> MissingWorkAlertCard(verified,record,onDismiss)
        }
    }
}

@Composable
private fun MissingWorkAlertCard(connection: TeamConnection, alert: JSONObject, onResolved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AdmCard {
        Text(alert.optString("workerName","Çalışan"),style=MaterialTheme.typography.titleSmall)
        Text(alert.optString("message","Çalışma bilgisi eksik."))
        Text(alert.optString("workDate"),style=MaterialTheme.typography.bodySmall)
        val phone=alert.optString("phone").filter { it.isDigit() || it=='+' }
        if(phone.isNotBlank()) AdmAction("Çalışanı ara",{
            runCatching{context.startActivity(Intent(Intent.ACTION_DIAL,Uri.parse("tel:$phone")))}
                .onFailure{error="Telefon uygulaması açılamadı."}
        },icon=Icons.Default.Call,primary=false)
        AdmAction("İlgilenildi",{
            scope.launch {
                busy=true
                error=""
                try {
                    TeamApi(connection).json("/api/admin/reminders/${TeamApi.id(alert.getString("id"))}/resolve","POST",JSONObject())
                    onResolved()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (problem: Exception) {
                    error=problem.message ?: "Uyarı kapatılamadı."
                } finally { busy=false }
            }
        },icon=Icons.Default.Check,primary=false,enabled=!busy)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun TeamLeavePanel(session: TeamConnection, refresh: Int, targetId: String? = null, onDone: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var requests by remember(session) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var error by remember(session) { mutableStateOf("") }
    var busy by remember(session) { mutableStateOf(false) }
    var selected by remember(session) { mutableStateOf<JSONObject?>(null) }
    var decision by remember(session) { mutableStateOf("approved") }
    var reason by remember(session) { mutableStateOf("") }
    LaunchedEffect(session, refresh, targetId) {
        busy = true; error = ""
        try {
            val api = TeamApi(session)
            requests = if (targetId == null) api.json("/api/admin/leave").rows("requests")
                else listOf(api.json("/api/admin/leave/${TeamApi.id(targetId)}").getJSONObject("request")
                    .also { require(it.getString("id") == targetId) { "Bağlantıdaki talep doğrulanamadı." } })
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "İzin talepleri alınamadı." }
        finally { busy = false }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    if (!busy && error.isBlank() && requests.isEmpty()) AdmCard {
        AdmEmpty("Bekleyen izin yok", "Çalışanların izin talepleri burada görünecek.", Icons.Default.CalendarToday)
    }
    requests.forEach { request ->
        AdmCard {
            val kind = when (request.optString("kind")) {
                "leave" -> "Yıllık izin"; "sick" -> "Hastalık"; "off" -> "Çalışılmayan gün"; else -> "Diğer"
            }
            Text(request.optString("workerName"), style = MaterialTheme.typography.titleMedium)
            Text("$kind · ${request.optString("startDate")} – ${request.optString("endDate")}")
            val note = request.optString("note")
            if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AdmAction("Onayla", { selected = request; decision = "approved"; reason = "" }, Modifier.weight(1f), Icons.Default.Check, enabled = !busy)
                AdmAction("Reddet", { selected = request; decision = "rejected"; reason = "" }, Modifier.weight(1f), Icons.Default.Close, primary = false, enabled = !busy)
            }
        }
    }
    selected?.let { request ->
        AlertDialog(onDismissRequest = { if (!busy) selected = null },
            title = { Text(if (decision == "approved") "İzni onayla" else "İzni reddet") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${request.optString("workerName")} · ${request.optString("startDate")} – ${request.optString("endDate")}")
                    OutlinedTextField(value = reason, onValueChange = { reason = it.take(500) }, label = { Text("Not (isteğe bağlı)") })
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true; error = ""
                        try {
                            val id = TeamApi.id(request.getString("id"))
                            TeamApi(session).json("/api/admin/leave/$id/decide", "POST",
                                JSONObject().put("revision", request.getInt("revision")).put("decision", decision).put("reason", reason))
                            requests = requests.filterNot { it.optString("id") == id }
                            selected = null
                            onDone(if (decision == "approved") "İzin onaylandı." else "İzin reddedildi.")
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "İzin kararı kaydedilemedi."; selected = null }
                        finally { busy = false }
                    }
                }) { Text("Kararı kaydet") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { selected = null }) { Text("Vazgeç") } })
    }
}
