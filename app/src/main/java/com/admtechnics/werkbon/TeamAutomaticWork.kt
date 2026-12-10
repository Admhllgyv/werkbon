package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Only confirmed mappings can trigger approval-free work import. */
internal object TeamAutomaticWork {
    data class Binding(val worker:Worker,val project:Project,val projectKey:String)
    data class Summary(val added:Int,val recovered:Int,val unmatched:Int,val warnings:List<String>)
    private val lock=Mutex()

    fun resolve(ctx:Context,session:TeamConnection,row:JSONObject,state:AppState,bindings:List<TeamProjectKeys.Binding>,allowPaused:Boolean=false):Binding? {
        if((TeamRestoreGate.paused(ctx)&&!allowPaused)||TeamWorkerLinks.hasDraft(ctx,session.url))return null
        val confirmed=TeamWorkerLinks.confirmed(ctx,session.url,state.workers.map { it.name })
        val worker=state.workers.singleOrNull { confirmed[it.name]==row.optString("workerId")&&confirmed[it.name]?.isNotBlank()==true }?:return null
        if(confirmed.values.count { it==row.optString("workerId") }!=1)return null
        val remote=bindings.singleOrNull { it.projectId==row.optString("projectId") }?:return null
        if(!Regex("[a-f0-9]{64}").matches(remote.key))return null
        val project=state.projects.singleOrNull { TeamProjectKeys.matches(it,remote) }?:return null
        return Binding(worker,project,remote.key)
    }

    private fun sameWork(a:JSONObject,b:JSONObject):Boolean =
        listOf("id","workerId","projectId","workDate","start","end","breakMinutes","revision").all { a.getString(it)==b.getString(it) }

    private suspend fun complete(api:TeamApi,row:JSONObject) {
        val id=TeamApi.id(row.getString("id"))
        val response=api.json("/api/admin/entries/$id/complete-import","POST",JSONObject().put("revision",row.getInt("revision"))).getJSONObject("entry")
        check(response.optString("status")=="imported"&&response.optBoolean("automaticImport")&&sameWork(row,response)) { "Sunucu aktarımı doğrulamadı." }
    }

    private fun rows(response:JSONObject):List<JSONObject>{
        val a=response.optJSONArray("entries")?:return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    // Runs when the manager opens or refreshes the incoming-work pane; no modal approval required.
    suspend fun reconcile(ctx:Context,session:TeamConnection,pending:JSONObject,exported:JSONObject):Summary =
        lock.withLock {
            withContext(Dispatchers.IO){
                val candidates=rows(pending).filter { it.optString("status")=="submitted" }
                val recovering=rows(exported).filter { it.optBoolean("automaticImport")&&it.optString("status")=="approved" }
                if(candidates.isEmpty()&&recovering.isEmpty())return@withContext Summary(0,0,0,emptyList())
                if(!TeamCorrectionSync.tryBeginTransfer(ctx))return@withContext Summary(0,0,0,emptyList())
                try {
                val api=TeamApi(session)
                val bindings=TeamCatalogSync.projectBindings(api)
                var added=0;var recovered=0;var unmatched=0
                val warnings=mutableListOf<String>()
                suspend fun process(row:JSONObject,prepared:Boolean){
                    val label=row.optString("workerName")+" · "+row.optString("workDate")
                    currentCoroutineContext().ensureActive()
                    // Finish one already-started claim even when the foreground lifecycle stops.
                    // Never start the next claim after cancellation.
                    withContext(NonCancellable) {
                    try{
                        check(TeamCredentials.load(ctx)==session) { "Ekip bağlantısı değişti." }
                        if(TeamLocalWorkAuthority.decided(ctx,"team:"+TeamApi.id(row.getString("id"))))return@withContext
                        val binding=resolve(ctx,session,row,Store.load(ctx),bindings)
                        if(binding==null){unmatched++;return@withContext}
                        val ready=if(prepared)row else {
                            val date=TeamImport.date(row.getString("workDate"))
                            if(date>LocalDate.now(ZoneId.of("Europe/Amsterdam"))){warnings.add("$label: gelecekteki çalışma aktarılmadı.");return@withContext}
                            TeamImport.checkPendingWork(ctx,row,binding.worker,binding.project)
                            val id=TeamApi.id(row.getString("id"))
                            api.json("/api/admin/entries/$id/prepare-import","POST",JSONObject()
                                .put("revision",row.getInt("revision")).put("workerId",row.getString("workerId"))
                                .put("workerName",binding.worker.name).put("projectKey",binding.projectKey)).getJSONObject("entry").also {
                                check(it.optBoolean("automaticImport")&&it.optString("status")=="approved"&&sameWork(row,it)) { "Sunucudaki çalışma değişti." }
                            }
                        }
                        val result=DataFiles.withLock {
                            check(TeamCredentials.load(ctx)==session) { "Ekip bağlantısı değişti." }
                            val latest=resolve(ctx,session,ready,Store.load(ctx),bindings)
                            check(latest==binding) { "Çalışan veya proje bağlantısı değişti." }
                            TeamImport.automaticWork(ctx,ready,binding.worker,binding.project,allowInsert=!prepared)
                        }
                        if(result.added)added++ else recovered++
                        complete(api,ready)
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){warnings.add("$label: "+(e.message?:"Aktarım tamamlanamadı."))}
                    }
                }
                for(row in recovering.take(200))process(row,true)
                for(row in candidates.take(200))process(row,false)
                if(candidates.size>200||recovering.size>200)warnings.add("Daha fazla kayıt var. Sonraki yenilemede işlenecek.")
                Summary(added,recovered,unmatched,warnings)
                } finally { TeamCorrectionSync.endTransfer() }
            }
        }

    suspend fun recoverExplicit(ctx:Context,session:TeamConnection,row:JSONObject,selectedWorker:String,selectedProject:Project):TeamImport.Result =
        lock.withLock {
            withContext(Dispatchers.IO) {
                check(TeamCorrectionSync.tryBeginTransfer(ctx)) { "Başka bir saat veya fatura işlemi devam ediyor." }
                try {
                val api=TeamApi(session)
                val bindings=TeamCatalogSync.projectBindings(api)
                val result=DataFiles.withLock {
                    check(!TeamLocalWorkAuthority.decided(ctx,"team:"+TeamApi.id(row.getString("id")))){"Bu kayıt APK'da yönetiliyor; eski gönderim tekrar aktarılmaz."}
                    val binding=resolve(ctx,session,row,Store.load(ctx),bindings)
                        ?:error("Önce kesin çalışan ve proje bağlantısını kurun.")
                    require(binding.worker.name==selectedWorker&&binding.project==selectedProject) { "Kayıt farklı bir çalışana veya projeye aktarılamaz." }
                    TeamImport.automaticWork(ctx,row,binding.worker,binding.project,allowInsert=true)
                }
                complete(api,row)
                result
                } finally { TeamCorrectionSync.endTransfer() }
            }
        }
}
