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
internal fun TeamSettings(state: AppState, initialPage: Int = 0, initialHistory:Boolean=false, focusWorker:String?=null,connectionOnly:Boolean=false,compactRecords:Boolean=false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountMode = initialPage == 4
    var connection by remember { mutableStateOf(TeamCredentials.load(ctx)) }
    var url by remember { mutableStateOf(connection?.url ?: TeamCredentials.lastUrl(ctx)) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(JSONObject()) }
    var drafts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var draftsError by remember { mutableStateOf("") }
    var showNewWork by remember { mutableStateOf(false) }
    var approved by remember { mutableStateOf(JSONObject()) }
    var history by remember { mutableStateOf(JSONObject()) }
    var historyError by remember { mutableStateOf("") }
    val historyRevision by TeamHistoryDismissals.changes.collectAsState()
    var dismissRows by remember{mutableStateOf<List<Pair<String,JSONObject>>?>(null)}
    var siteUsers by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var workerLinks by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(initialPage) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var selectedLocalSource by remember{mutableStateOf<String?>(null)}
    val localRevision by WeekStore.changes.collectAsState()
    val inboxRevision by TeamWorkInbox.changes.collectAsState()
    val decisionRevision by TeamLocalWorkAuthority.changes.collectAsState()
    val localWorkRows=remember(localRevision){reportWork(WeekStore.load(ctx)).filter{it.entry.sourceId.startsWith("team:")}}
    val localInbox=remember(connection?.url,inboxRevision,decisionRevision,localRevision){
        runCatching{connection?.let{TeamWorkInbox.pending(ctx,it.url)}.orEmpty()}
    }
    var inboxWarning by remember{mutableStateOf("")}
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
            else {
                if(TeamCorrectionSync.adoptLegacyForAuthority(ctx))notice="Eski portal bekleyişi arşivlendi; APK saatleri korundu."
            }
            // Cache each successful work read before asking the portal for another.
            // Other server sections may be unavailable; the cached inbox remains usable.
            suspend fun receive(path:String,previous:JSONObject):JSONObject{
                return try{
                    val response=api.json(path)
                    try{
                        withContext(Dispatchers.IO){
                            DataFiles.withLock{
                                if(TeamCredentials.load(ctx)==saved&&!TeamRestoreGate.paused(ctx))
                                    TeamWorkInbox.receive(ctx,saved.url,response)
                            }
                        }
                    }catch(e:CancellationException){throw e}
                    catch(_:Exception){inboxWarning="Gelen kayıt arşivi güncellenemedi; mevcut kayıtlar korundu."}
                    response
                }catch(e:CancellationException){throw e}
                catch(_:Exception){
                    inboxWarning="Portal bağlantısı yok. Daha önce alınan saatleri düzenleyebilirsiniz."
                    // Keep the last UI data but do not use it as a new automatic import source.
                    previous
                }
            }
            inboxWarning=""
            var freshPending=JSONObject()
            var freshApproved=JSONObject()
            val receivedPending=receive("/api/admin/pending",pending)
            if(receivedPending!==pending)freshPending=receivedPending
            pending=receivedPending
            val receivedApproved=receive("/api/admin/export" + if (recoverHistory) "?includeImported=true" else "",approved)
            if(receivedApproved!==approved)freshApproved=receivedApproved
            approved=receivedApproved
            if(!recoverHistory&&!TeamRestoreGate.paused(ctx)) {
                val automatic=TeamAutomaticWork.reconcile(ctx,saved,freshPending,freshApproved)
                notice=listOfNotNull(
                    "${automatic.added} çalışma APK'ya kaydedildi.".takeIf { automatic.added>0 },
                    "${automatic.recovered} mevcut çalışma için aktarım kontrolü yapıldı.".takeIf { automatic.recovered>0 },
                    "${automatic.unmatched} kayıt için kesin çalışan/proje eşleştirmesi gerekiyor.".takeIf { automatic.unmatched>0 },
                    automatic.warnings.firstOrNull()
                ).joinToString(" ")
            }
            try { drafts=api.json("/api/admin/entry-drafts").rows("entries");draftsError="" }
            catch(e:Exception) { drafts=emptyList();draftsError=e.message?:"Taslaklar alınamadı." }
            try { history = api.json("/api/admin/entry-review-history"); historyError = "" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { historyError = e.message ?: "Geçmiş alınamadı." }
        } catch (e: Exception) { error = e.message ?: "Gelen kayıtlar alınamadı." }
        finally { busy = false }
    }

    if(!accountMode&&page==1&&connection==null)TeamLocalApprovedWork(localWorkRows){selectedLocalSource=it}
    if (connection == null && !accountMode) {
        if(!compactRecords)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            AdmAction("Bekleyen",{page=0},Modifier.weight(1f),primary=page==0)
            AdmAction("Onaylı",{page=1},Modifier.weight(1f),primary=page==1)
        }
        if(page==0)AdmAction("Çalışma ekle",{showNewWork=true},icon=Icons.Default.Add)
        AdmCard {
            AdmEmpty("Ekip bağlantısı gerekli", "Ayarlar → Çalışanlar → Hesaplar ve senkronizasyon bölümünden bağlantıyı kurun.", Icons.Default.Groups)
        }
    } else if (connection == null) {
        AdmCard {
            AdmSection("Ekip bağlantısı", Icons.Default.Groups)
            Text("Eşleşen tamamlanmış saatler otomatik aktarılır. Fişler ve istisnalar ayrı kontrol edilir.")
            Text("Ekip portalında kullandığınız yönetici hesabıyla giriş yapın. Çalışan hesapları bu ekranı bağlayamaz.", style = MaterialTheme.typography.bodySmall)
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
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: java.io.IOException) { error = "Ekip portalına ulaşılamadı. Adresi ve internet bağlantısını kontrol edin." }
                    catch (e: Exception) { error = e.message ?: "Bağlantı kurulamadı." }
                    finally { busy = false }
                }
            }, icon = Icons.Default.Link, enabled = !busy && url.isNotBlank() && username.isNotBlank() && password.isNotEmpty())
        }
    } else {
        if(!compactRecords||accountMode)AdmCard {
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
            Text(if(focusWorker==null) "Çalışan hesabı ve şifre çalışan kartından oluşturulur. Doğrulanmış hesaplar otomatik bağlanır." else "Yalnız eski veya çakışan bir hesabı doğrulamak için bu ekranı kullanın.", style = MaterialTheme.typography.bodySmall)
            for (worker in state.workers.filter{it.profile.active&&it.name==focusWorker}) {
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
            val roster=TeamStaffRoster.current(state.workers)
            AdmSection("APK çalışanları",Icons.Default.Groups)
            roster.forEach{person->
                val account=TeamStaffRoster.currentAccount(person,siteUsers,workerLinks[person.name].orEmpty(),workerLinks[person.name].orEmpty())
                AdmListRow(person.name,when {
                    account==null->"Etkin çalışan web hesabı yok / doğrulanmadı"
                    account.optString("role")=="admin"->"Yönetici · Portal hesabı bağlı"
                    else->"Portal hesabı bağlı"
                },Icons.Default.PersonOutline)
            }
            val retirementPending=TeamStaffRoster.pendingRetirements(state.workers,connection!!.url,siteUsers,
                TeamWorkerLinks.confirmed(ctx,connection!!.url,state.workers.map{it.name}),workerLinks)
            if(retirementPending.isNotEmpty())FinanceNotice("${retirementPending.size} eski çalışan hesabının kapatılması / doğrulanması bekliyor. APK çalışan listesi değişti; portal erişimi henüz kapanmış sayılmaz.",true)
            TeamAccountResetPanel(connection!!,siteUsers,enabled=!busy&&!paused,onDone={notice=it;refresh++})
            var restoreReview by remember{mutableStateOf(false)}
            fun synchronize(approveRestoredSnapshot:Boolean){
                val active = connection ?: return
                scope.launch {
                    busy = true; error = ""; notice = ""
                    try {
                        if(approveRestoredSnapshot){
                            val snapshot = state.workers.associate { it.name to workerLinks[it.name].orEmpty() }
                            val answer = withContext(Dispatchers.IO) {
                                TeamWorkerLinks.saveDraft(ctx,active.url,snapshot)
                                TeamCatalogSync.synchronizeSelected(ctx,active,snapshot,approveRestoredSnapshot=true)
                            }
                            notice = "${answer.optInt("workers")} çalışan, ${answer.optInt("projects")} proje ve ${answer.optInt("work")} çalışma kaydı siteye eşitlendi."
                        }else{
                            notice=withContext(Dispatchers.IO){TeamCatalogSync.synchronize(ctx,Store.load(ctx))?.summary}
                                ?:"Eşitleme başka bir işlem nedeniyle bekliyor."
                        }
                        refresh++
                    } catch (e: Exception) { error = e.message ?: "Site eşitleme başarısız." }
                    finally { busy = false }
                }
            }
            if(paused){
                FinanceNotice(TeamRestoreGate.MESSAGE,true)
                connection?.let{TeamReceiptReviewPanel(it,enabled=!busy)}
            }
            AdmAction(if(busy)"Site eşitleniyor…" else "Projeleri ve saatleri siteye eşitle",{
                if(paused)restoreReview=true else synchronize(false)
            },icon=Icons.Default.Sync,enabled=!busy)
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
                    connection?.let{TeamReceiptReviewPanel(it,enabled=!busy)}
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
                    AdmAction("Onaylı", { page = 1 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 1)
                    AdmAction("Eksikler", { page = 2 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 2)
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdmAction("İzin talepleri", { page = 3 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 3)
                    AdmAction("İade / iptal", { page = 5 }, Modifier.weight(1f).fillMaxHeight(), primary = page == 5)
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        if(compactRecords&&!accountMode){
            TextButton(onClick={refresh++},enabled=!busy){
                Icon(Icons.Default.Refresh,null,Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Yenile")
            }
            if(TeamRestoreGate.paused(ctx))FinanceNotice(TeamRestoreGate.MESSAGE,true)
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (accountMode) {
            // Current employees and their permissions are managed only from their APK cards.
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
            val localSources=localWorkRows.map{it.entry.sourceId}.toSet()
            // Onaylı is the local ledger; unprocessed portal-approved messages
            // also belong to the incoming list, not to the hours already counted.
            val visibleHistory=remember(history,connection?.url,historyRevision){
                connection?.let{active->TeamHistoryDismissals.visible(ctx,active.url,"work",history.rows("entries"))}.orEmpty()
            }
            val visibleWhatsAppHistory=remember(history,connection?.url,historyRevision){
                connection?.let{active->TeamHistoryDismissals.visible(ctx,active.url,"whatsapp",history.rows("unmapped"))}.orEmpty()
            }
            val candidates=when(page){
                0 -> localInbox.getOrDefault(emptyList())+pending.rows("entries")+
                    approved.rows("entries").filter{it.optString("status")=="approved"}+drafts
                1 -> if(recoverHistory)approved.rows("entries").filter{it.optString("status")=="imported"} else emptyList()
                5 -> visibleHistory
                else -> response.rows("entries")
            }
            val entries=candidates.sortedByDescending{it.optInt("revision",0)}.distinctBy{it.optString("id")}.filter{row->
                if(page!=0&&page!=1)true else {
                    val source="team:"+row.optString("id")
                    source !in localSources&&!TeamLocalWorkAuthority.decided(ctx,source)
                }
            }.sortedWith(compareByDescending<JSONObject>{it.optString("workDate")}.thenByDescending{it.optString("start")})
            if(page==1)TeamLocalApprovedWork(localWorkRows){selectedLocalSource=it}
            if(page==0){
                AdmAction("Çalışma ekle",{showNewWork=true},icon=Icons.Default.Add)
                Text("Daha önce alınan saatler telefonda saklanır. Kaydedene veya silene kadar burada kalır.",style=MaterialTheme.typography.bodySmall)
                if(inboxWarning.isNotBlank())Text(inboxWarning,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
                if(localInbox.isFailure)Text("Gelen kayıt arşivi okunamadı. Mevcut saatler korunuyor.",color=MaterialTheme.colorScheme.error)
                if(draftsError.isNotBlank())Text(draftsError,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
            }
            val receipts = response.rows("receipts")
            val unmapped = if(page==5)visibleWhatsAppHistory else response.rows("unmapped")
            if(page==5){
                val clearable=(entries.map{"work" to it}+unmapped.map{"whatsapp" to it})
                    .filter{(kind,row)->TeamHistoryDismissals.key(kind,row)!=null}
                if(clearable.isNotEmpty()){
                    Text("İade ve iptal geçmişini listeden kaldırabilirsiniz. Çalışma kayıtları ve yeniden aktarım koruması değişmez.",style=MaterialTheme.typography.bodySmall)
                    AdmAction("Geçmişi temizle",{dismissRows=clearable},icon=Icons.Default.DeleteOutline,primary=false)
                }
            }
            if(unmapped.isNotEmpty()) {
                AdmSection(if(page==5) "İptal edilen WhatsApp kayıtları" else "WhatsApp · Proje eşleştirme",Icons.Default.Chat)
                unmapped.forEach { row ->
                    AdmCard(padding=0.dp) {
                        val status=when(row.optString("status")){"open"->"Bitiş bekleniyor";"cancelled"->"İptal";else->"Proje seçin"}
                        AdmListRow(row.optString("workerName")+" · "+row.optString("workDate"),
                            row.optString("city")+" · "+row.optString("company")+"\n"+row.optString("start")+"–"+(if(row.isNull("end")) "…" else row.optString("end"))+" · "+status,
                            Icons.Default.Chat,onClick={selectedRequest=row})
                        if(page==5&&TeamHistoryDismissals.key("whatsapp",row)!=null)
                            TextButton(onClick={dismissRows=listOf("whatsapp" to row)}){Text("Listeden kaldır",color=MaterialTheme.colorScheme.error)}
                    }
                }
            }
            if (entries.isEmpty() && receipts.isEmpty() && unmapped.isEmpty() && !busy && (page!=1||localWorkRows.isEmpty())&&(page!=5||pending.rows("correctionRequests").isEmpty())) AdmCard {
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
                    if(page==5&&TeamHistoryDismissals.key("work",row)!=null)
                        TextButton(onClick={dismissRows=listOf("work" to row)}){Text("Listeden kaldır",color=MaterialTheme.colorScheme.error)}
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
                Text(if(recoverHistory)"Yalnız telefondaki kayıtları göster" else "Eski portal kayıtlarını da göster")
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

    dismissRows?.let{records->
        AdmConfirm(if(records.size==1)"Kayıt listeden kaldırılsın mı?" else "İade / iptal listesi temizlensin mi?",
            "${records.size} geçmiş kayıt bu APK'daki listeden kaldırılacak. Saatler, fişler, portal işlem geçmişi ve yeniden aktarımı önleyen kayıtlar silinmez. Yeni bir iade veya iptal yeniden görünür.",
            if(records.size==1)"Kaldır" else "Temizle",onConfirm={
                val active=connection
                try{
                    check(active!=null){"Ekip bağlantısı tanımlı değil."}
                    TeamHistoryDismissals.dismiss(ctx,active.url,records)
                    notice="Geçmiş listesi güncellendi."
                }catch(e:Exception){error=e.message?:"Geçmiş temizlenemedi."}
                dismissRows=null
            },onDismiss={dismissRows=null},destructive=true)
    }
    selectedLocalSource?.let{source->
        localWorkRows.singleOrNull{it.entry.sourceId==source}?.let{row->
            TeamImportedWorkEditor(state,row,{selectedLocalSource=null},{message->
                selectedLocalSource=null;notice=message;refresh++
            })
        }
    }
    val record = selected
    val session = connection
    if(showNewWork) TeamNewWorkSheet(state,{showNewWork=false},{message->
        showNewWork=false;notice=message;refresh++
    })
    val request = selectedRequest
    if(request!=null&&session!=null) TeamWhatsAppProjectReview(session,request,{selectedRequest=null},{message->
        selectedRequest=null;notice=message;refresh++
    })
    if (record != null && session != null) {
        val done: (String) -> Unit = { message -> selected = null; notice = message; refresh++ }
        val source=runCatching{TeamApi.id(record.getString("id"))}.getOrNull()
        val approvedRecord=record.optString("status") in setOf("approved","imported")
        val localWork=remember(record,selectedIsReceipt,localRevision){
            if(!selectedIsReceipt&&source!=null)reportWork(WeekStore.load(ctx)).singleOrNull{it.entry.sourceId=="team:$source"} else null
        }
        val localReceipt=remember(record,selectedIsReceipt){
            if(approvedRecord&&selectedIsReceipt&&source!=null)reportExpenses(ExpenseStore.load(ctx)).singleOrNull{it.expense.id=="team_$source"} else null
        }
        when{
            localWork!=null->TeamImportedWorkEditor(state,localWork,{selected=null},done)
            localReceipt!=null->ExpensesSection(state,TeamImport.weekKey(localReceipt.date),localReceipt.expense.day,
                initialExpenseId=localReceipt.expense.id,onEditorClosed={selected=null;refresh++})
            !selectedIsReceipt->
                TeamPendingWorkReview(state,session,record,{selected=null},done)
            else->TeamReviewSheet(state,session,record,selectedIsReceipt,onDismiss={selected=null},onDone=done)
        }
    }
}

@Composable
private fun TeamLocalApprovedWork(rows:List<ReportWork>,onOpen:(String)->Unit){
    AdmSection("APK'daki kayıtlı çalışmalar",Icons.Default.Schedule)
    if(rows.isEmpty())Text("Telefona kayıtlı ekip çalışması yok.",style=MaterialTheme.typography.bodySmall)
    rows.sortedByDescending{it.date}.forEach{row->
        val entry=row.entry
        AdmCard(padding=0.dp){
            AdmListRow(entry.worker+" · "+row.date,entry.project+"\n"+hm(entry.start)+"–"+hm(entry.end)+" · "+entry.pause+" dk mola",
                Icons.Default.Schedule,onClick={onOpen(entry.sourceId)})
        }
    }
    Text("Bu liste telefondan okunur. Portal bağlantısı olmadan da düzenlenebilir ve silinebilir.",style=MaterialTheme.typography.bodySmall)
}

/** Same local manager form and durable correction path as the Werkbon day card. */
@Composable
private fun TeamImportedWorkEditor(state:AppState,work:ReportWork,onDismiss:()->Unit,onDone:(String)->Unit){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val projects=rememberActiveProjectLabels(state)
    var busy by remember(work){mutableStateOf(false)}
    var error by remember(work){mutableStateOf("")}
    fun change(replacement:WorkEntry?){
        if(busy)return
        if(replacement==work.entry){onDismiss();return}
        busy=true;error=""
        scope.launch{
            try{
                TeamCorrectionSync.changeFromWerkbon(ctx,TeamCorrectionSync.Located(work.date,work.entry),replacement)
                onDone("APK kaydı güncel · portal ayrı eşitlenir.")
                scope.launch(Dispatchers.IO){runCatching{TeamCatalogSync.synchronize(ctx,Store.load(ctx))}}
            }catch(cancelled:CancellationException){throw cancelled}
            catch(e:Exception){error=e.message?:"Düzeltme tamamlanamadı."}
            finally{busy=false}
        }
    }
    WorkEntryEditor(work.entry,projects,listOf(work.entry.worker),false,onDismiss,{change(it)},{change(null)},
        state::workDefaults,busy=busy,error=error)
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
            if (!isReceipt) Picker("Werkbon çalışanı", workerName, state.workers.filter{it.profile.active||it.name==workerName}.map { it.name }, { workerName = it })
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
