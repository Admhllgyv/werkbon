package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Foreground only; server receives no request without a device-bound saved admin session. */
internal object TeamForegroundSync {
    const val INTERVAL_MS=60_000L
    data class Status(val connected:Boolean=false,val checkedAt:Long=0,val waiting:Int=0,val message:String="")
    private val mutableStatus=MutableStateFlow(Status())
    val status:StateFlow<Status> = mutableStatus
    private val mutableUpdates=MutableStateFlow(0L)
    val updates:StateFlow<Long> = mutableUpdates
    private val mutex=Mutex()
    private var dirtyCatalog=false
    private var catalogSession:String?=null
    private var lastCatalogAt=0L
    private var publicationWarning=""
    private var lastMirroredWorkRevision=-1L
    private var lastMirroredDecisionRevision=-1L

    suspend fun refresh(ctx:Context,forcePublish:Boolean=false)=mutex.withLock{
        withContext(Dispatchers.IO){
            val session=TeamCredentials.load(ctx)
            if(session==null){mutableStatus.value=Status();dirtyCatalog=false;catalogSession=null;publicationWarning="";return@withContext}
            if(TeamRestoreGate.paused(ctx)){
                mutableStatus.value=mutableStatus.value.copy(message=TeamRestoreGate.MESSAGE)
                dirtyCatalog=true
                return@withContext
            }
            if(catalogSession!=session.url){dirtyCatalog=true;catalogSession=session.url;lastCatalogAt=0L;publicationWarning=""}
            if(forcePublish||System.currentTimeMillis()-lastCatalogAt>=300_000L||WeekStore.changes.value!=lastMirroredWorkRevision||TeamLocalWorkAuthority.changes.value!=lastMirroredDecisionRevision)dirtyCatalog=true
            val before=WeekStore.changes.value
            try {
                if(TeamCorrectionSync.adoptLegacyForAuthority(ctx))dirtyCatalog=true
                if(TeamReceiptCorrection.pending(ctx)){
                    try{if(TeamReceiptCorrection.resume(ctx,session))mutableUpdates.value=mutableUpdates.value+1}
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){/* Receipt transport is independent of work reflection. */}
                }
                val api=TeamApi(session)
                // Failure to fetch incoming messages is independent of publishing
                // already saved local decisions.
                val transportWarnings=mutableListOf<String>()
                suspend fun readIncoming(path:String):org.json.JSONObject{
                    val response=try{api.json(path)}
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){
                        transportWarnings.add("Gelen bilgiler henüz alınamadı; telefondaki liste korundu.")
                        return org.json.JSONObject()
                    }
                    try{
                        DataFiles.withLock{
                            if(TeamCredentials.load(ctx)==session&&!TeamRestoreGate.paused(ctx))
                                TeamWorkInbox.receive(ctx,session.url,response)
                        }
                    }catch(e:Exception){transportWarnings.add("Gelen kayıt arşivi güncellenemedi; mevcut saatler korundu.")}
                    return response
                }
                val pending=readIncoming("/api/admin/pending")
                val exported=readIncoming("/api/admin/export")
                val summary=try{TeamAutomaticWork.reconcile(ctx,session,pending,exported)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){TeamAutomaticWork.Summary(0,0,0,listOf("Otomatik eşleştirme yapılamadı; gelen liste APK'da duruyor."))}
                if(summary.added>0||summary.recovered>0)dirtyCatalog=true
                if(dirtyCatalog&&TeamCredentials.load(ctx)==session){
                    val sendingRevision=WeekStore.changes.value
                    val decisionRevision=TeamLocalWorkAuthority.changes.value
                    val publication=TeamCatalogSync.synchronize(ctx,Store.load(ctx))
                    if(publication!=null){
                        dirtyCatalog=false
                        lastCatalogAt=System.currentTimeMillis()
                        lastMirroredWorkRevision=sendingRevision
                        lastMirroredDecisionRevision=decisionRevision
                        publicationWarning=if(publication.deferred>0)
                            "${publication.deferred} eşleşme veya saat grubu portal aktarımı için kontrol bekliyor." else ""
                    }
                }
                val waiting=runCatching{TeamWorkInbox.pending(ctx,session.url).size}.getOrDefault(summary.unmatched)
                mutableStatus.value=Status(true,System.currentTimeMillis(),waiting,
                    listOfNotNull(
                        publicationWarning.takeIf{it.isNotBlank()},
                        (transportWarnings+summary.warnings).firstOrNull()
                    ).joinToString(" "))
                if(summary.added>0||summary.recovered>0)mutableUpdates.value=mutableUpdates.value+1
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                mutableStatus.value=Status(true,mutableStatus.value.checkedAt,message="Senkronizasyon tamamlanamadı. Bağlantı ve Ekip kayıtlarını kontrol edin.")
            }finally{
                if(WeekStore.changes.value!=before){
                    dirtyCatalog=true
                    mutableUpdates.value=mutableUpdates.value+1
                }
            }
        }
    }
}
