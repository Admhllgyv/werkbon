package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.sync.withLock

/** Builds a complete, validated APK snapshot. No local records are mutated. */
internal object TeamCatalogSync {
    private fun stable(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun projectKey(p: Project): String = TeamProjectKeys.legacy(p)

    suspend fun projectBindings(api: TeamApi): List<TeamProjectKeys.Binding> =
        TeamProjectKeys.parse(api.json("/api/admin/apk-project-links").getJSONArray("links"))

    private fun isoDate(weekKey: String, day: Int): String {
        require(day in 0..6) { "Haftalık kayıt günü geçersiz." }
        val parts = Regex("^(\\d{4})-W(\\d{1,2})$").matchEntire(weekKey)
            ?: throw IllegalArgumentException("Haftalık kayıt tarihi geçersiz: $weekKey")
        return mondayOf(parts.groupValues[1].toInt(), parts.groupValues[2].toInt()).plusDays(day.toLong()).toString()
    }

    private fun cents(rate: Double): Int {
        require(rate.isFinite() && rate >= 0.0 && rate <= 100000.0) { "Çalışan saatlik ücreti geçersiz." }
        return Math.round(rate * 100).toInt()
    }


    /**
     * Automatic, best-effort snapshot after startup and local saves. No web record
     * is approved here: approval remains an explicit APK review action.
     * A missing one-time worker/account mapping is an explicit setup prerequisite.
     */
    private val synchronizationLock = kotlinx.coroutines.sync.Mutex()

    /** Local-only office/inactive people need no portal login unless historical work or an existing binding requires it. */
    internal fun requiredNames(ctx:Context,state:AppState,confirmed:Map<String,String>):Set<String>{
        val history=WeekStore.load(ctx).values.flatten().map{it.worker}.toSet()
        return state.workers.filter{it.isField(LocalDate.now())||it.name in history||confirmed[it.name].orEmpty().isNotBlank()}.map{it.name}.toSet()
    }

    data class Publication(val workers: Int,val work: Int,val deferred: Int,val retirements: Int) {
        val summary get() = "$workers çalışan / $work çalışma · $deferred yansıma bekliyor" +
            if(retirements>0) " · $retirements hesap kapatma bekliyor" else ""
    }

    suspend fun synchronize(ctx: Context, state: AppState): Publication? =
        synchronizationLock.withLock {
            if(!TeamRestoreGate.tryBeginPublication(ctx))return@withLock null
            try{
                val session=TeamCredentials.load(ctx)?:return@withLock null
                val api=TeamApi(session)
                val remote=api.json("/api/admin/users").getJSONArray("users")
                val users=(0 until remote.length()).map{remote.getJSONObject(it)}
                val retirementPending=TeamStaffRoster.closeRetired(ctx,session,users)
                val before=projectBindings(api)
                try{
                    val outgoing=DataFiles.withLock{catalogPayload(Store.load(ctx),before,automatic=true)}
                    require(TeamCredentials.load(ctx)==session)
                    api.json("/api/admin/apk-project-catalog","PUT",outgoing)
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(_:Exception){/* Existing verified project keys remain usable. */}
                val bindings=projectBindings(api)
                val latest=DataFiles.withLock{Store.load(ctx)}
                val links=TeamWorkerLinks.reconcileVerified(ctx,session.url,latest.workers.map{it.name},users)
                val answer=sendMirrors(ctx,session,api,latest,users,links,bindings)
                Publication(answer.optInt("workers"),answer.optInt("work"),answer.optInt("deferred"),retirementPending)
            }finally{TeamRestoreGate.endPublication()}
        }

    /** Manual and automatic uploads share the same lock; selection is a fixed snapshot. */
    suspend fun synchronizeSelected(ctx: Context,session: TeamConnection,links: Map<String,String>,approveRestoredSnapshot:Boolean=false): JSONObject =
        synchronizationLock.withLock {
            check(TeamRestoreGate.tryBeginPublication(ctx,allowPaused=approveRestoredSnapshot)){TeamRestoreGate.MESSAGE}
            try{
            require(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti."}
            val latest = DataFiles.withLock { Store.load(ctx) }
            require(links.keys == latest.workers.map { it.name }.toSet()) {
                "Çalışan listesi değişti. Hesap seçimlerini yenileyin."
            }
            val prior=TeamWorkerLinks.confirmed(ctx,session.url,latest.workers.map{it.name})
            require(requiredNames(ctx,latest,prior).all{links[it].orEmpty().isNotBlank()}){"Geçmişe bağlı veya aktif saha çalışanının hesap eşleşmesi eksik."}
            require(links.values.any{it.isNotBlank()}){"Eşitlenecek bağlı çalışan yok. Proje kataloğu bağımsız eşitlenir."}
            val answer = publish(ctx,session,latest,links)
            check(answer.optInt("deferred")==0){"APK kayıtları korundu; bazı portal yansımaları bekliyor."}
            val required=requiredNames(ctx,latest,TeamWorkerLinks.confirmed(ctx,session.url,latest.workers.map{it.name}))
            TeamWorkerLinks.confirm(ctx,session.url,links,optional=links.keys-required)
            if(approveRestoredSnapshot&&TeamRestoreGate.paused(ctx))TeamRestoreGate.finishReviewedPublication(ctx)
            answer
            }finally{TeamRestoreGate.endPublication()}
        }

    // Explicit single-account binding. Never mark the full-history draft as confirmed.
    suspend fun bindForManagement(ctx:Context,session:TeamConnection,name:String,id:String):Unit=
        synchronizationLock.withLock{
            check(TeamRestoreGate.tryBeginPublication(ctx,allowPaused=true)){"Başka bir portal işlemi devam ediyor."}
            try{
            require(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti."}
            val state=DataFiles.withLock{Store.load(ctx)}
            val worker=state.workers.singleOrNull{it.name==name}?:error("Çalışan kaydı bulunamadı.")
            val names=state.workers.map{it.name}
            val priorSelection=TeamWorkerLinks.selection(ctx,session.url,names)
            require(priorSelection[name].orEmpty() in listOf("",id)){"Başka bir hesap seçilmiş."}
            val selected=priorSelection+(name to id)
            val confirmed=TeamWorkerLinks.confirmed(ctx,session.url,names)
            val api=TeamApi(session)
            fun rows(data:JSONObject):List<JSONObject>{val a=data.getJSONArray("users");return (0 until a.length()).map{a.getJSONObject(it)}}
            val users=rows(api.json("/api/admin/users"))
            WorkerAccountResolution.validateChoice(worker,id,confirmed,selected,users)
            check(TeamWorkerLinks.selection(ctx,session.url,names)==priorSelection){"Hesap seçimi değişti."}
            if(WorkerAccountResolution.bound(name,confirmed[name].orEmpty(),id,users)==null){
                TeamWorkerLinks.saveDraft(ctx,session.url,selected)
                val result=api.json("/api/admin/apk-worker-rates","PUT",JSONObject().put("workers",JSONArray().put(
                    JSONObject().put("name",name).put("userId",id).put("rateCents",cents(WorkerPay.hourly(worker,LocalDate.now())?:0.0)))))
                require(result.optBoolean("ok")&&result.optInt("workers")==1){"Hesap eşleştirmesi doğrulanamadı."}
            }
            val fresh=rows(api.json("/api/admin/users"))
            require(WorkerAccountResolution.bound(name,confirmed[name].orEmpty(),id,fresh)?.optString("id")==id){"Sunucu hesabı doğrulanamadı."}
            require(TeamWorkerLinks.reconcileVerified(ctx,session.url,names,fresh)[name]==id){"Doğrulanan hesap telefona kaydedilemedi."}
            }finally{TeamRestoreGate.endPublication()}
        }

    /** Create the login only for a saved employee. Never persist the password. */
    suspend fun createEmployeeAccount(ctx:Context,session:TeamConnection,name:String,username:String,password:String,phone:String,recoverId:String?=null,admin:Boolean=false):String =
        synchronizationLock.withLock {
            check(TeamRestoreGate.tryBeginPublication(ctx,allowPaused=true)){"Başka bir portal işlemi devam ediyor."}
            try {
                require(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}
                val state=DataFiles.withLock{Store.load(ctx)}
                val worker=state.workers.singleOrNull{it.name==name&&it.profile.active}?:error("Önce çalışanı APK'ya kaydedin.")
                val login=WorkerAccountResolution.normalizeUsername(username)
                require(WorkerAccountResolution.validUsername(login)){"Kullanıcı adı geçersiz."}
                require(WorkerAccountResolution.validPassword(password)){"Şifre 8–256 karakter olmalı."}
                val role=if(admin&&recoverId==null)"admin" else "employee"
                val api=TeamApi(session)
                val payload=JSONObject().put("name",worker.name).put("username",login).put("password",password)
                    .put("phone",workerPhone(phone,state.compCountry)).put("role",role)
                    .put("rateCents",cents(WorkerPay.hourly(worker,LocalDate.now())?:0.0))
                if(recoverId!=null){
                    val remote=api.json("/api/admin/users").getJSONArray("users")
                    val existing=(0 until remote.length()).map{remote.getJSONObject(it)}
                    val names=state.workers.map{it.name}
                    val account=WorkerAccountResolution.validateRecovery(worker,recoverId,login,
                        TeamWorkerLinks.confirmed(ctx,session.url,names),TeamWorkerLinks.selection(ctx,session.url,names),existing)
                    payload.put("recoverUserId",recoverId).put("phone",account.optString("phone"))
                }
                val result=api.json("/api/admin/apk-worker-account","POST",payload).getJSONObject("user")
                val id=TeamApi.id(result.getString("id"))
                val rows=api.json("/api/admin/users").getJSONArray("users")
                val users=(0 until rows.length()).map{rows.getJSONObject(it)}
                val exact=users.singleOrNull{it.optString("id")==id&&it.optString("apkSourceWorker")==name&&it.optString("username")==login&&it.optBoolean("active")}
                require(exact!=null&&exact.optString("role")==role){"Oluşturulan portal hesabı doğrulanamadı."}
                require(TeamWorkerLinks.reconcileVerified(ctx,session.url,state.workers.map{it.name},users)[name]==id){"Hesap oluşturuldu ancak eski bağlantı çakışıyor. Hesabı tekrar oluşturmayın."}
                id
            }finally{TeamRestoreGate.endPublication()}
        }

    private suspend fun publish(ctx: Context,session: TeamConnection,state: AppState,links: Map<String,String>,automatic:Boolean=false): JSONObject {
        val api=TeamApi(session)
        val priorBindings=projectBindings(api)
        val outgoing=DataFiles.withLock{catalogPayload(state,priorBindings,automatic)}
        require(TeamCredentials.load(ctx)==session)
        val result=api.json("/api/admin/apk-project-catalog","PUT",outgoing)
        require(result.optBoolean("ok")){"Proje listesi gönderilemedi."}
        val rates=JSONArray()
        for(worker in state.workers){
            val id=links[worker.name].orEmpty()
            if(id.isNotBlank())rates.put(JSONObject().put("name",worker.name).put("userId",id)
                .put("rateCents",cents(WorkerPay.hourly(worker,LocalDate.now())?:0.0)))
        }
        if(rates.length()>0)api.json("/api/admin/apk-worker-rates","PUT",JSONObject().put("workers",rates))
        val users=api.json("/api/admin/users").getJSONArray("users").let{a->(0 until a.length()).map{a.getJSONObject(it)}}
        return sendMirrors(ctx,session,api,state,users,links,projectBindings(api)).put("projects",result.optInt("projects"))
    }

    internal data class MirrorBatch(val requests:List<JSONObject>,val deferred:Int)
    internal fun mirrorPayloads(ctx:Context,state:AppState,users:List<JSONObject>,links:Map<String,String>,
        bindings:List<TeamProjectKeys.Binding>,url:String):MirrorBatch=DataFiles.withLock{
        val rows=WeekStore.load(ctx).flatMap{(key,entries)->entries.mapIndexed{index,e->Triple(key,index,e)}}
        val keys=state.projects.groupBy(TeamProjectKeys::label).mapNotNull{(label,list)->
            val p=list.singleOrNull()?:return@mapNotNull null
            bindings.singleOrNull{TeamProjectKeys.matches(p,it)}?.let{label to it.key}
        }.toMap()
        fun makeRow(record:Triple<String,Int,WorkEntry>,includeRate:Boolean,worker:Worker?=null):JSONObject?{
            val (key,index,e)=record
            val label=resolveProject(state,e.project)?.let(TeamProjectKeys::label)?:return null
            val projectKey=keys[label]?:return null
            if(!Regex("[a-f0-9]{64}").matches(projectKey))return null
            if(e.sourceId.startsWith("team:")&&!TeamLocalWorkAuthority.matchesPortal(ctx,e.sourceId,url))return null
            val source=e.sourceId.ifBlank{stable("$key|$index|${e.worker}|${e.project}|${e.start}|${e.pause}|${e.end}")}
            if(!Regex("(team:[a-f0-9]{32}|[a-f0-9]{64})").matches(source))return null
            if(e.start !in 0..1439||e.end !in 1..1439||e.pause !in 0..720||e.end-e.start<=e.pause)return null
            val date=runCatching{isoDate(key,e.day)}.getOrNull()?:return null
            val row=JSONObject().put("sourceId",source).put("workerName",e.worker).put("projectKey",projectKey)
                .put("workDate",date).put("start",hm(e.start)).put("end",hm(e.end)).put("breakMinutes",e.pause)
            if(includeRate){
                val pay=worker?.let{WorkerPay.hourly(it,LocalDate.parse(date))}?:return null
                val earned = Math.round(pay*e.netMinutes()*100/60.0)
                val rate = cents(pay)
                if(rate !in 0..10_000_000||earned !in 0L..240_000_000L)return null
                row.put("rateCents",rate).put("earnedCents",earned)
            }
            return row
        }
        fun packet(worker:JSONObject?,work:List<JSONObject>,retired:Set<String> = emptySet(),partial:Boolean=false)=
            JSONObject().put("version",1).put("worker",worker?:JSONObject.NULL)
                .put("work",JSONArray(work)).put("retired",JSONArray(retired.sorted())).apply {
                    if(partial)put("partial",true)
                }
        fun uniqueRows(rows:List<JSONObject>):List<JSONObject> {
            val counts=rows.groupingBy{it.getString("sourceId")}.eachCount()
            return rows.filter{counts[it.getString("sourceId")]==1}
        }
        val requests=mutableListOf<JSONObject>()
        var deferred=0
        val sourceRows=rows.filter{it.third.sourceId.startsWith("team:")&&TeamLocalWorkAuthority.matchesPortal(ctx,it.third.sourceId,url)}
        val retired=TeamLocalWorkAuthority.retired(ctx,url).filter{Regex("team:[a-f0-9]{32}").matches(it)}.toSet()
        val exact=uniqueRows(sourceRows.mapNotNull{makeRow(it,false)}).filterNot{it.getString("sourceId") in retired}
        deferred+=sourceRows.size-exact.size
        exact.chunked(10_000).forEach{requests.add(packet(null,it))}
        retired.chunked(10_000).forEach{requests.add(packet(null,emptyList(),it.toSet()))}
        for(worker in state.workers){
            val id=links[worker.name].orEmpty()
            val own=rows.filter{it.third.worker==worker.name}
            if(id.isBlank()||users.count{it.optString("id")==id&&it.optString("apkSourceWorker")==worker.name&&it.optBoolean("active",true)}!=1||
                links.values.count{it==id}!=1){
                if(own.any{!it.third.sourceId.startsWith("team:")})deferred++
                continue
            }
            val items=uniqueRows(own.mapNotNull{makeRow(it,true,worker)})
            val partial=items.size!=own.size||items.size>10_000
            if(partial)deferred++
            val defaults=worker.workDefaults()
            val profile=JSONObject().put("name",worker.name).put("userId",id).put("rateCents",cents(WorkerPay.hourly(worker,LocalDate.now())?:0.0))
                .put("workDefaults",JSONObject().put("start",defaults[0]).put("pause",defaults[1]).put("end",defaults[2]))
            if(items.isEmpty()&&!partial)requests.add(packet(profile,emptyList()))
            items.chunked(10_000).forEach{requests.add(packet(profile,it,partial=partial))}
        }
        MirrorBatch(requests,deferred)
    }

    private suspend fun sendMirrors(ctx:Context,session:TeamConnection,api:TeamApi,state:AppState,users:List<JSONObject>,
        links:Map<String,String>,bindings:List<TeamProjectKeys.Binding>):JSONObject{
        val batch=mirrorPayloads(ctx,state,users,links,bindings,session.url)
        var workers=0;var work=0;var deferred=batch.deferred
        for(request in batch.requests){
            require(TeamCredentials.load(ctx)==session)
            try{
                val result=try{api.json("/api/admin/apk-work-mirror","PUT",request)}
                catch(e:TeamApi.HttpFailure){
                    if(e.status!=409||request.isNull("worker")||request.optBoolean("partial"))throw e
                    // A legacy conflict must not block other rows, and this retry cannot prune history.
                    api.json("/api/admin/apk-work-mirror","PUT",JSONObject(request.toString()).put("partial",true))
                }
                require(result.optBoolean("ok"))
                workers+=result.optInt("workers");work+=result.optInt("work")
                deferred+=result.optJSONArray("skipped")?.length()?:0
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){deferred++}
        }
        return JSONObject().put("ok",deferred==0).put("workers",workers).put("work",work).put("deferred",deferred)
    }

    internal fun catalogPayload(
        state:AppState,
        bindings:List<TeamProjectKeys.Binding>,
        automatic:Boolean=false
    ):JSONObject {
        val projects = JSONArray()
        val keyByLabel = TeamProjectKeys.plan(state.projects,bindings)
        if (automatic) {
            check(state.projects.isNotEmpty() && bindings.filter { it.active }.all { it.key in keyByLabel.values }) {
                "Yerel proje listesi eksik. Portal geçmişini korumak için kataloğu kontrol edip elle eşitleyin."
            }
        }
        for (p in state.projects) {
            val sourceKey = keyByLabel.getValue(TeamProjectKeys.label(p))
            val row=JSONObject().put("sourceKey",sourceKey).put("code",p.code)
                .put("name",p.name).put("city",p.city).put("customerName",p.customerName).put("active",!p.archived)
            val bound=bindings.singleOrNull{ it.key==sourceKey }
            if(bound!=null&&!TeamProjectKeys.matches(p.identity(),bound)){
                check(p.previous.any{TeamProjectKeys.matches(it,bound)})
                row.put("previousIdentity",JSONObject().put("code",bound.code).put("name",bound.name)
                    .put("customerName",bound.customer))
            }
            projects.put(row)
        }
        val customerWorkflows=JSONArray()
        for(customer in state.customers){
            customerWorkflows.put(JSONObject().put("customerName",customer.name)
                .put("signatureRequired",customer.workflow.signatureRequired)
                .put("signatureReminder",customer.workflow.signatureReminder)
                .put("whatsappUpdates",customer.workflow.whatsappUpdates))
        }
        return JSONObject().put("strictProjectIdentity",true).put("catalogComplete",true)
            .put("automatic",automatic).put("projects",projects).put("customerWorkflows",customerWorkflows)
    }

    fun payload(ctx: Context, state: AppState, users: List<JSONObject>, links: Map<String, String>,
                bindings: List<TeamProjectKeys.Binding> = emptyList(), automatic:Boolean=false): JSONObject {
        val workers = JSONArray()
        val byName = state.workers.associateBy { it.name }
        require(byName.size == state.workers.size) { "Aynı isimde birden fazla Werkbon çalışanı var." }
        val userIds = HashSet<String>()
        val required=requiredNames(ctx,state,links)
        for (worker in state.workers) {
            val userId = links[worker.name].orEmpty()
            if(userId.isBlank()&&worker.name !in required)continue
            require(userId.isNotBlank()) { "${worker.name} için site kullanıcısını seçin." }
            require(users.any { it.optString("id") == userId }) {
                "${worker.name} için geçerli bir site hesabı seçin."
            }
            require(userIds.add(userId)) { "İki Werkbon çalışanı aynı site hesabına bağlanamaz." }
            val defaults=worker.workDefaults()
            workers.put(JSONObject().put("name",worker.name).put("userId",userId).put("rateCents",cents(WorkerPay.hourly(worker,LocalDate.now())?:0.0))
                .put("workDefaults",JSONObject().put("start",defaults[0]).put("pause",defaults[1]).put("end",defaults[2])))
        }
        val catalog=catalogPayload(state,bindings,automatic)
        val keyByLabel=TeamProjectKeys.plan(state.projects,bindings)
        val rows = JSONArray()
        for ((key, entries) in WeekStore.load(ctx)) for ((index, e) in entries.withIndex()) {
            require(byName.containsKey(e.worker)) { "Çalışma kaydındaki çalışan yok: ${e.worker}" }
            val projectKey = resolveProject(state,e.project)?.let{keyByLabel[TeamProjectKeys.label(it)]} ?: throw IllegalArgumentException("Çalışma kaydındaki proje bulunamadı: ${e.project}")
            require(e.start in 0..1439 && e.end in 1..1439 && e.end > e.start + e.pause) { "Geçersiz saat kaydı: $key" }
            val sourceId = if(e.sourceId.isNotBlank()) e.sourceId else stable("$key|$index|${e.worker}|${e.project}|${e.start}|${e.pause}|${e.end}")
            val date=isoDate(key,e.day)
            val historicalRate=WorkerPay.hourly(byName.getValue(e.worker),LocalDate.parse(date))?:error("Tarihli çalışan ücreti geçersiz.")
            rows.put(JSONObject().put("sourceId",sourceId).put("workerName",e.worker)
                .put("projectKey",projectKey).put("workDate",date).put("rateCents",cents(historicalRate))
                .put("start",hm(e.start)).put("end",hm(e.end)).put("breakMinutes",e.pause))
        }
        // Only employee-facing preferences cross the team API: no billing rates, VAT, mail or financial settings.
        return catalog.put("workers",workers).put("work",rows)
    }
}
