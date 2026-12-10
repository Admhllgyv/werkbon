package com.admtechnics.werkbon

import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

/** A portal row is an incoming message. Owner decisions never wait for remote approval. */
@Composable
internal fun TeamPendingWorkReview(state:AppState,session:TeamConnection,record:JSONObject,onDismiss:()->Unit,onDone:(String)->Unit){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val id=record.getString("id")
    val originalDate=remember(id){TeamImport.date(record.getString("workDate"))}
    var date by remember(id){mutableStateOf(originalDate)}
    val projects=rememberActiveProjectLabels(state)
    val workers=state.workers.filter{it.isField(date)}.map{it.name}
    val initial=remember(id){
        val worker=TeamWorkSync.worker(ctx,session,record,state)?.name.orEmpty()
        val project=TeamWorkSync.project(ctx,session,record,state)?.let(TeamProjectKeys::label).orEmpty()
        val start=TeamImport.minutes(record.getString("start"))
        val end=if(record.isNull("end"))minOf(start+525,1439) else TeamImport.minutes(record.getString("end"))
        WorkEntry(originalDate.dayOfWeek.value-1,project,worker,start,record.getInt("breakMinutes"),end)
    }
    var busy by remember(id){mutableStateOf(false)}
    var error by remember(id){mutableStateOf("")}
    if(record.optString("status")=="cancelled"){
        AdmSheet("İptal edilen gönderim",onDismiss,record.optString("workerName")){
            Text(originalDate.toString()+" · "+record.optString("projectName"))
            Text(record.optString("start")+"–"+record.optString("end"))
            Text(record.optString("rejectionReason"),style=MaterialTheme.typography.bodySmall)
        }
        return
    }
    fun perform(block:()->String){
        if(busy)return
        busy=true;error=""
        scope.launch{
            try{
                val message=withContext(Dispatchers.IO){block()}
                onDone(message)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"APK işlemi tamamlanamadı."}
            finally{busy=false}
        }
    }
    val info=buildString{
        append("Gelen bilgi: "+record.optString("workerName")+" · "+record.optString("projectCode")+" "+record.optString("projectName"))
        if(record.isNull("end"))append("\nBitiş henüz gönderilmemiş; öneriyi kontrol edin.")
        if(record.optString("note").isNotBlank())append("\nNot: "+record.optString("note"))
        append("\nKaydetme ve silme APK'da yapılır. Portal sonucu ayrı yansıtılır.")
    }
    WorkEntryEditor(initial,projects,workers,false,onDismiss,{draft->
        perform{
            val result=TeamLocalWorkAuthority.acceptIncoming(ctx,session.url,record,date,draft)
            if(result.added)"APK'ya kaydedildi · portal ayrı eşitlenir." else "Kayıt zaten APK'da; mevcut saatler değiştirilmedi."
        }
    },{
        perform{
            TeamLocalWorkAuthority.discardIncoming(ctx,session.url,record)
            "Gönderim APK'da silindi; yeniden içeri alınmaz."
        }
    },state::workDefaults,busy,error,date,{date=it},preserveTimeOnWorkerChange=true,
        sourceInfo=info,saveLabel="APK'ya kaydet",deleteConfirmText="Gelen saatler APK'ya alınmayacak. Silme kararı saklanacak ve portal ayrı güncellenecek.")
}

/** Manager-created hours use the local registry, without a portal session. */
@Composable
internal fun TeamNewWorkSheet(state:AppState,onDismiss:()->Unit,onDone:(String)->Unit){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var date by remember{mutableStateOf(LocalDate.now())}
    val projects=rememberActiveProjectLabels(state)
    val workers=state.workers.filter{it.isField(date)}.map{it.name}
    val initial=remember{
        val worker=workers.firstOrNull().orEmpty()
        val times=state.workDefaults(worker)
        WorkEntry(date.dayOfWeek.value-1,projects.firstOrNull().orEmpty(),worker,times[0],times[1],times[2])
    }
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    WorkEntryEditor(initial,projects,workers,true,onDismiss,{draft->
        if(!busy){
            busy=true;error=""
            scope.launch{
                try{
                    withContext(Dispatchers.IO){TeamLocalWorkAuthority.addManual(ctx,date,draft)}
                    onDone("Çalışma APK'ya kaydedildi · portal ayrı eşitlenir.")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.message?:"Çalışma kaydedilemedi."}
                finally{busy=false}
            }
        }
    },{},state::workDefaults,busy,error,date,{date=it},sourceInfo="Yerel çalışan ve proje listesi · portal bağlantısı gerekmez.")
}
