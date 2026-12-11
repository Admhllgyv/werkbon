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

/** Verified automatic intake writes locally; portal publication is a separate operation. */
internal object TeamAutomaticWork {
    data class Binding(val worker:Worker,val project:Project,val projectKey:String)
    data class Summary(val added:Int,val recovered:Int,val unmatched:Int,val warnings:List<String>)
    private val lock=Mutex()

    fun resolve(ctx:Context,session:TeamConnection,row:JSONObject,state:AppState,bindings:List<TeamProjectKeys.Binding>,allowPaused:Boolean=false):Binding? {
        if(TeamRestoreGate.paused(ctx)&&!allowPaused)return null
        val confirmed=TeamWorkerLinks.confirmed(ctx,session.url,state.workers.map { it.name })
        val worker=state.workers.singleOrNull { it.profile.active&&confirmed[it.name]==row.optString("workerId")&&confirmed[it.name]?.isNotBlank()==true }?:return null
        val selection=TeamWorkerLinks.selection(ctx,session.url,state.workers.map{it.name})
        if(confirmed.values.count{it==row.optString("workerId")}!=1||
            selection[worker.name]!=confirmed[worker.name]||
            selection.values.count{it==row.optString("workerId")}!=1)return null
        val remote=bindings.singleOrNull { it.projectId==row.optString("projectId") }?:return null
        if(!Regex("[a-f0-9]{64}").matches(remote.key))return null
        val project=state.projects.singleOrNull { TeamProjectKeys.matches(it,remote) }?:return null
        return Binding(worker,project,remote.key)
    }

    private fun rows(response:JSONObject):List<JSONObject>{
        val a=response.optJSONArray("entries")?:return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    // Never hold a transfer lock across a network request. All work writes are
    // serialized with invoice creation by the local data lock.
    suspend fun reconcile(ctx:Context,session:TeamConnection,pending:JSONObject,exported:JSONObject):Summary =
        lock.withLock {
            withContext(Dispatchers.IO){
                if(TeamRestoreGate.paused(ctx))return@withContext Summary(0,0,0,emptyList())
                val candidates=(rows(pending).filter{it.optString("status")=="submitted"}+
                    rows(exported).filter{it.optString("status")=="approved"}).distinctBy{it.optString("id")}
                if(candidates.isEmpty())return@withContext Summary(0,0,0,emptyList())
                val bindings=TeamCatalogSync.projectBindings(TeamApi(session))
                var added=0;var recovered=0;var unmatched=0
                val warnings=mutableListOf<String>()
                for(row in candidates.take(200)){
                    currentCoroutineContext().ensureActive()
                    try{
                        val result=DataFiles.withLock{
                            if(TeamRestoreGate.paused(ctx)||TeamCredentials.load(ctx)!=session)return@withLock null
                            val source="team:"+TeamApi.id(row.getString("id"))
                            if(TeamLocalWorkAuthority.decided(ctx,source))return@withLock null
                            val existing=WeekStore.load(ctx).flatMap{(key,entries)->entries.filter{it.sourceId==source}.map{key to it}}
                            check(existing.size<=1){"Aynı kaynak birden fazla yerel kayıtta var."}
                            if(existing.isNotEmpty())return@withLock null
                            // Legacy prepared claims with no surviving local copy need explicit
                            // review. Do not silently recreate work lost before this upgrade.
                            if(row.optString("status")=="approved"&&row.optBoolean("automaticImport")){
                                unmatched++;return@withLock null
                            }
                            val binding=resolve(ctx,session,row,Store.load(ctx),bindings)
                            if(binding==null){unmatched++;return@withLock null}
                            val date=TeamImport.date(row.getString("workDate"))
                            if(date>LocalDate.now(ZoneId.of("Europe/Amsterdam"))){
                                unmatched++;return@withLock null
                            }
                            val entry=WorkEntry(date.dayOfWeek.value-1,TeamProjectKeys.label(binding.project),binding.worker.name,
                                TeamImport.minutes(row.getString("start")),row.getInt("breakMinutes"),TeamImport.minutes(row.getString("end")),source)
                            TeamLocalWorkAuthority.acceptIncoming(ctx,session.url,row,date,entry)
                        }
                        if(result!=null){if(result.added)added++ else recovered++}
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){warnings.add(row.optString("workerName")+" · "+row.optString("workDate")+": "+(e.message?:"Yerel aktarım kontrolü gerekli."))}
                }
                if(candidates.size>200)warnings.add("Daha fazla kayıt var. Sonraki yenilemede işlenecek.")
                Summary(added,recovered,unmatched,warnings)
            }
        }

    suspend fun recoverExplicit(ctx:Context,session:TeamConnection,row:JSONObject,selectedWorker:String,selectedProject:Project):TeamImport.Result =
        withContext(Dispatchers.IO){
            val date=TeamImport.date(row.getString("workDate"))
            val entry=WorkEntry(date.dayOfWeek.value-1,TeamProjectKeys.label(selectedProject),selectedWorker,
                TeamImport.minutes(row.getString("start")),row.getInt("breakMinutes"),TeamImport.minutes(row.getString("end")))
            TeamLocalWorkAuthority.acceptIncoming(ctx,session.url,row,date,entry)
        }
}
