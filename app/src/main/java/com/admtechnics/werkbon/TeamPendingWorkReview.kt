package com.admtechnics.werkbon

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

private data class ReviewProject(val id:String,val label:String)
private data class ReviewDraft(val day:String,val project:String,val start:Int,val end:Int,val pause:String,val note:String) {
    companion object {
        fun from(row:JSONObject)=ReviewDraft(row.getString("workDate"),row.getString("projectId"),
            reminderClockMinutes(row.getString("start")),reminderClockMinutes(row.getString("end")),
            row.getInt("breakMinutes").toString(),row.optString("note"))
    }
    fun payload(revision:Int):JSONObject {
        TeamImport.date(day)
        val minutes=pause.toIntOrNull()
        require(minutes!=null&&minutes in 0..720&&end>start&&minutes<end-start) { "Başlangıç, bitiş ve mola saatlerini kontrol edin." }
        require(note.length<=2000) { "Not en fazla 2000 karakter olmalı." }
        return JSONObject().put("revision",revision).put("workDate",day).put("projectId",TeamApi.id(project))
            .put("start",reminderClock(start)).put("end",reminderClock(end)).put("breakMinutes",minutes).put("note",note)
    }
}

@Composable
internal fun TeamPendingWorkReview(state:AppState,session:TeamConnection,record:JSONObject,onDismiss:()->Unit,onDone:(String)->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var row by remember(record) { mutableStateOf(record) }
    var draft by remember(record) { mutableStateOf(ReviewDraft.from(record)) }
    var projects by remember(record) { mutableStateOf<List<ReviewProject>>(emptyList()) }
    var projectError by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var decision by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    val id=TeamApi.id(row.getString("id"))
    val status=row.getString("status")
    val pending=status=="submitted"
    val editable=pending&&projects.isNotEmpty()
    val dirty=draft!=ReviewDraft.from(row)
    val projectLabel=projects.singleOrNull { it.id==draft.project }?.label
    LaunchedEffect(session,id,refresh) {
        if(pending) {
            loading=true; projectError=""
            try {
                val list=TeamApi(session).json("/api/admin/entry-review-projects").getJSONArray("projects")
                val raw=(0 until list.length()).map { list.getJSONObject(it) }
                projects=raw.map { p ->
                    val label=listOf(p.optString("city"),p.optString("code"),p.optString("name"),p.optString("customerName")).filter { it.isNotBlank() }.joinToString(" · ")
                    ReviewProject(TeamApi.id(p.getString("id")),label)
                }.let { all->all.map { p->if(all.count { it.label==p.label }>1) p.copy(label=p.label+" · "+p.id) else p } }
            } catch(e:CancellationException){throw e}
            catch(e:Exception){projects=emptyList();projectError=e.message?:"Proje listesi alınamadı."}
            finally{loading=false}
        }
    }
    fun perform(block:suspend ()->Unit) {
        scope.launch {
            if(busy)return@launch
            busy=true;error=""
            try{block()}catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"İşlem tamamlanamadı."}
            finally{busy=false}
        }
    }
    AdmSheet("Çalışma kontrolü",{if(!busy)onDismiss()},row.optString("workerName")) {
        AdmCard {
            AdmListRow(row.optString("workerName"),when(status){"cancelled"->"İptal edildi";"rejected"->"Düzeltme istendi";else->"Onay bekliyor"},Icons.Default.PersonOutline)
            if(!pending){
                Text(row.getString("workDate")+" · "+row.optString("projectCity")+" · "+row.optString("projectName"))
                Text(row.getString("start")+"–"+row.getString("end")+" · "+row.getInt("breakMinutes")+" dk mola")
                Text(row.optString("rejectionReason"),color=MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Çalışma günü",style=MaterialTheme.typography.labelMedium)
                AdmAction(draft.day,{
                    val day=TeamImport.date(draft.day)
                    DatePickerDialog(ctx,{_,y,m,d->draft=draft.copy(day=LocalDate.of(y,m+1,d).toString())},day.year,day.monthValue-1,day.dayOfMonth).show()
                },icon=Icons.Default.CalendarToday,primary=false,enabled=!busy)
                if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if(projectError.isNotBlank()){
                    Text(projectError,color=MaterialTheme.colorScheme.error)
                    AdmAction("Projeleri yenile",{refresh++},primary=false,enabled=!busy)
                }
                if(projects.isNotEmpty()) Picker("Proje / müşteri",projectLabel.orEmpty(),projects.map{it.label},{ label->
                    if(!busy) draft=draft.copy(project=projects.single{it.label==label}.id)
                })
                else Text(row.optString("projectCity")+" · "+row.optString("projectCode")+" "+row.optString("projectName"))
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Başlangıç",style=MaterialTheme.typography.labelMedium)
                        AdmAction(reminderClock(draft.start),{pickTime(ctx,draft.start){draft=draft.copy(start=it)}},icon=Icons.Default.Schedule,primary=false,enabled=!busy)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Bitiş",style=MaterialTheme.typography.labelMedium)
                        AdmAction(reminderClock(draft.end),{pickTime(ctx,draft.end){draft=draft.copy(end=it)}},icon=Icons.Default.Schedule,primary=false,enabled=!busy)
                    }
                }
                AdmField("Mola (dakika)",draft.pause,{if(!busy)draft=draft.copy(pause=it)},keyboardType=KeyboardType.Number,icon=Icons.Default.Schedule)
                val pause=draft.pause.toIntOrNull()
                if(pause!=null&&pause>=0&&draft.end-draft.start>=pause)Text("Net çalışma: "+hoursText((draft.end-draft.start-pause)/60.0)+" sa",style=MaterialTheme.typography.titleSmall)
                AdmField("Not",draft.note,{if(!busy)draft=draft.copy(note=it)},multiline=true)
                if(dirty) Text("Değişiklikler henüz kaydedilmedi. Önce kaydedin, ardından onaylayın.",style=MaterialTheme.typography.bodySmall)
                AdmAction("Düzenlemeyi kaydet",{
                    perform {
                        require(projectLabel!=null){"Etkin bir proje seçin."}
                        row=TeamApi(session).json("/api/admin/entries/$id","PUT",draft.payload(row.getInt("revision"))).getJSONObject("entry")
                        draft=ReviewDraft.from(row);notice="Değişiklik kaydedildi. Henüz onaylanmadı."
                    }
                },icon=Icons.Default.Save,primary=false,enabled=dirty&&editable&&!busy)
                AdmAction("Onayla",{
                    perform{
                        require(!dirty){"Önce değişiklikleri kaydedin."}
                        val worker=TeamWorkSync.worker(ctx,session,row,state)
                        val project=TeamWorkSync.project(ctx,session,row,state)
                        if(worker!=null&&project!=null)withContext(Dispatchers.IO){TeamImport.checkPendingWork(ctx,row,worker,project)}
                        val approved=TeamApi(session).json("/api/admin/entries/$id/approve","POST",JSONObject().put("revision",row.getInt("revision"))).getJSONObject("entry")
                        if(worker==null||project==null)onDone("Onaylandı. Werkbon eşleştirmesini Onaylı bölümünde tamamlayın.")
                        else {
                            val message=try{
                                val result=withContext(Dispatchers.IO){
                                    TeamImport.work(ctx,approved,worker,project).also{TeamWorkSync.remember(ctx,session,approved,worker,project)}
                                }
                                try{TeamApi(session).acknowledge(entryId=id);if(result.added)"Onaylandı ve Werkbon'a işlendi." else "Kayıt zaten vardı; tekrar eklenmedi."}
                                catch(e:CancellationException){throw e}
                                catch(_:Exception){"Werkbon'a işlendi. Sunucu aktarım işareti bekliyor."}
                            }catch(e:CancellationException){throw e}
                            catch(e:Exception){"Onaylandı; aktarım bekliyor: "+(e.message?:"Yerel kayıtları kontrol edin.")}
                            onDone(message)
                        }
                    }
                },icon=Icons.Default.Check,enabled=!dirty&&!busy&&projectLabel!=null)
            }
        }
        if(status!="cancelled") AdmCard {
            Text("Kayıt işlemleri",style=MaterialTheme.typography.titleSmall)
            if(pending)AdmAction("Düzeltmeye gönder",{decision="reject";reason=""},icon=Icons.Default.Edit,primary=false,enabled=!busy&&!dirty)
            AdmAction("Kaydı iptal et",{decision="cancel";reason=""},icon=Icons.Default.Close,primary=false,enabled=!busy&&!dirty)
            if(decision.isNotBlank()){
                Text(if(decision=="cancel")"İptal edilen saatler aktarılmaz. Geçmiş ve fişler korunur." else "Çalışan açıklamayı görebilir ve saatleri yeniden gönderebilir.",style=MaterialTheme.typography.bodySmall)
                AdmField("Açıklama",reason,{reason=it},multiline=true)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    AdmAction("Vazgeç",{decision="";reason=""},Modifier.weight(1f),primary=false,enabled=!busy)
                    AdmAction(if(decision=="cancel")"İptali onayla" else "Gönder",{
                        perform{
                            require(reason.trim().length in 1..500){"Açıklama 1–500 karakter olmalı."}
                            TeamApi(session).json("/api/admin/entries/$id/$decision","POST",JSONObject().put("revision",row.getInt("revision")).put("reason",reason.trim()))
                            onDone(if(decision=="cancel")"Kayıt iptal edildi. Geçmiş korundu." else "Düzeltme isteği çalışanın hesabına kaydedildi.")
                        }
                    },Modifier.weight(1f),Icons.Default.Check,enabled=reason.isNotBlank()&&!busy)
                }
            }
        }
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
