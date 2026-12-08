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

    suspend fun synchronize(ctx: Context, state: AppState): String? =
        synchronizationLock.withLock {
            if(!TeamRestoreGate.tryBeginPublication(ctx))return@withLock null
            try{
            val latest = DataFiles.withLock { Store.load(ctx) }
            val session = TeamCredentials.load(ctx) ?: return@withLock null
            val api=TeamApi(session)
            val bindings=projectBindings(api)
            val catalog=DataFiles.withLock {
                TeamCorrectionSync.requireClear(ctx)
                catalogPayload(latest,bindings,automatic=true)
            }
            require(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti."}
            val catalogResult=api.json("/api/admin/apk-project-catalog","PUT",catalog)
            require(catalogResult.optBoolean("ok")) { "Proje listesi sunucuya aktarılamadı." }
            // Recover existing authoritative links without another manual selection.
            val remoteRows = api.json("/api/admin/users").getJSONArray("users")
            val users = (0 until remoteRows.length()).map { remoteRows.getJSONObject(it) }
            val links = TeamWorkerLinks.reconcileVerified(ctx,session.url,latest.workers.map { it.name },users)
            if (TeamWorkerLinks.hasDraft(ctx,session.url)) return@withLock "${catalogResult.optInt("projects")} proje / çalışan bağlantısı bekliyor"
            val confirmedRates=JSONArray()
            latest.workers.forEach { worker ->
                val userId=links[worker.name].orEmpty()
                if(userId.isNotBlank())confirmedRates.put(JSONObject().put("name",worker.name).put("userId",userId).put("rateCents",cents(WorkerPay.hourly(worker,LocalDate.now())?:0.0)))
            }
            if(confirmedRates.length()>0)api.json("/api/admin/apk-worker-rates","PUT",JSONObject().put("workers",confirmedRates))
            if (links.values.none{it.isNotBlank()} || requiredNames(ctx,latest,links).any{links[it].orEmpty().isBlank()}) return@withLock "${catalogResult.optInt("projects")} proje / çalışan bağlantısı bekliyor"
            val answer = publish(ctx,session,latest,links,automatic=true)
            "${answer.optInt("projects")} proje / ${answer.optInt("work")} çalışma"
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
            val selected=TeamWorkerLinks.selection(ctx,session.url,names)
            val confirmed=TeamWorkerLinks.confirmed(ctx,session.url,names)
            val api=TeamApi(session)
            fun rows(data:JSONObject):List<JSONObject>{val a=data.getJSONArray("users");return (0 until a.length()).map{a.getJSONObject(it)}}
            val users=rows(api.json("/api/admin/users"))
            WorkerAccountResolution.validateChoice(worker,id,confirmed,selected,users)
            check(TeamWorkerLinks.selection(ctx,session.url,names)==selected){"Hesap seçimi değişti."}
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
    suspend fun createEmployeeAccount(ctx:Context,session:TeamConnection,name:String,username:String,password:String,phone:String):String =
        synchronizationLock.withLock {
            check(TeamRestoreGate.tryBeginPublication(ctx,allowPaused=true)){"Başka bir portal işlemi devam ediyor."}
            try {
                require(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}
                val state=DataFiles.withLock{Store.load(ctx)}
                val worker=state.workers.singleOrNull{it.name==name&&it.profile.active}?:error("Önce çalışanı APK'ya kaydedin.")
                val login=username.trim().lowercase(java.util.Locale.ROOT)
                require(login.matches(Regex("[a-z0-9._-]{2,64}"))){"Kullanıcı adı harf, rakam, nokta, alt çizgi veya tire içermeli."}
                require(password.length in 12..200){"Şifre 12–200 karakter olmalı."}
                val api=TeamApi(session)
                val result=api.json("/api/admin/apk-worker-account","POST",JSONObject().put("name",worker.name)
                    .put("username",login).put("password",password).put("phone",workerPhone(phone,state.compCountry))
                    .put("rateCents",cents(WorkerPay.hourly(worker,LocalDate.now())?:0.0))).getJSONObject("user")
                val id=TeamApi.id(result.getString("id"))
                val rows=api.json("/api/admin/users").getJSONArray("users")
                val users=(0 until rows.length()).map{rows.getJSONObject(it)}
                val exact=users.singleOrNull{it.optString("id")==id&&it.optString("apkSourceWorker")==name&&it.optString("username")==login&&it.optBoolean("active")}
                require(exact!=null&&exact.optString("role")=="employee"){"Oluşturulan portal hesabı doğrulanamadı."}
                require(TeamWorkerLinks.reconcileVerified(ctx,session.url,state.workers.map{it.name},users)[name]==id){"Hesap oluşturuldu ancak eski bağlantı çakışıyor. Hesabı tekrar oluşturmayın."}
                id
            }finally{TeamRestoreGate.endPublication()}
        }

    private suspend fun publish(ctx: Context,session: TeamConnection,state: AppState,links: Map<String,String>,automatic:Boolean=false): JSONObject {
        val api = TeamApi(session)
        val users = api.json("/api/admin/users").optJSONArray("users")?.let { rows ->
            (0 until rows.length()).map { rows.getJSONObject(it) }
        }.orEmpty()
        val bindings = projectBindings(api)
        val outgoing = DataFiles.withLock { TeamCorrectionSync.requireClear(ctx);payload(ctx,state,users,links,bindings,automatic) }
        require(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti."}
        val answer = api.json("/api/admin/apk-sync", "PUT", outgoing)
        require(answer.optBoolean("ok")) { "Sunucu aktarımı onaylamadı." }
        val returned = answer.optJSONArray("projectLinks")
        if (returned != null) {
            for (i in 0 until returned.length()) {
                val pair = returned.getJSONObject(i)
                val remoteId = pair.optString("id")
                val localKey = pair.optString("sourceKey")
                if (remoteId.isNotBlank() && localKey.isNotBlank()) {
                    val sent = outgoing.getJSONArray("projects")
                    val info = (0 until sent.length()).map { sent.getJSONObject(it) }
                        .singleOrNull { it.getString("sourceKey")==localKey }
                    val project = info?.let { row -> state.projects.singleOrNull {
                        it.code==row.getString("code") && it.name==row.getString("name") && it.customerName==row.getString("customerName")
                    } }
                    TeamWorkSync.linkRemoteProject(ctx, session, remoteId, localKey, project)
                }
            }
        }
        return answer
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
            projects.put(JSONObject().put("sourceKey",sourceKey).put("code",p.code)
                .put("name",p.name).put("city",p.city).put("customerName",p.customerName).put("active",!p.archived))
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
            val projectKey = keyByLabel[e.project] ?: throw IllegalArgumentException("Çalışma kaydındaki proje bulunamadı: ${e.project}")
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
