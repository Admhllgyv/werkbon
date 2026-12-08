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
import java.util.UUID

private data class ReviewProject(val id:String,val label:String)
private data class ReviewDraft(val day:String,val project:String,val start:Int,val end:Int,val pause:String,val note:String) {
    companion object {
        fun from(row:JSONObject): ReviewDraft {
            val start = reminderClockMinutes(row.getString("start"))
            val end = if(row.isNull("end")) minOf(start+525,1439) else reminderClockMinutes(row.getString("end"))
            return ReviewDraft(row.getString("workDate"),row.getString("projectId"),start,end,
                row.getInt("breakMinutes").toString(),row.optString("note"))
        }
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
    val imported=status=="imported"
    val canEdit=status in setOf("draft","submitted","rejected","imported")
    val editable=canEdit&&projects.isNotEmpty()
    val dirty=draft!=ReviewDraft.from(row)
    val projectLabel=projects.singleOrNull { it.id==draft.project }?.label
    LaunchedEffect(session,id,status,refresh) {
        if(canEdit) {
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
            AdmListRow(row.optString("workerName"),when(status){"cancelled"->"İptal edildi";"rejected"->"Düzeltme istendi";"draft"->"Taslak";"imported"->"Werkbon'a aktarıldı";else->"Aktarım bekliyor"},Icons.Default.PersonOutline)
            if(!canEdit){
                Text(row.getString("workDate")+" · "+row.optString("projectCity")+" · "+row.optString("projectName"))
                Text(row.getString("start")+"–"+row.optString("end","…")+" · "+row.getInt("breakMinutes")+" dk mola")
                Text(row.optString("rejectionReason"),color=MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                if(status=="draft"&&row.isNull("end")) Text("Bitiş saati henüz girilmemiş. Önerilen bitişi kontrol ederek tamamlayın.",style=MaterialTheme.typography.bodySmall)
                if(status=="rejected") Text(row.optString("rejectionReason"),style=MaterialTheme.typography.bodySmall)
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
                if(dirty) Text("Değişiklikler henüz kaydedilmedi. Kaydedildiğinde aktarım yeniden kontrol edilir.",style=MaterialTheme.typography.bodySmall)
                AdmAction(if(pending||imported) "Düzenlemeyi kaydet" else "Kaydet ve gönder",{
                    perform {
                        require(projectLabel!=null){"Etkin bir proje seçin."}
                        val payload=draft.payload(row.getInt("revision"))
                        if(imported){
                            TeamCorrectionSync.change(ctx,session,row,payload.put("action","edit").put("reason",""))
                            onDone("Saatler düzeltildi. Eski kayıt geçmişte korundu; etkilenen imzaları kontrol edin.")
                        }else{
                            row=TeamApi(session).json("/api/admin/entries/$id","PUT",payload).getJSONObject("entry")
                            draft=ReviewDraft.from(row);notice="Değişiklik kaydedildi. Aktarım kontrolü bekliyor."
                        }
                    }
                },icon=Icons.Default.Save,primary=false,enabled=(dirty||(!pending&&!imported))&&editable&&!busy)
                if(pending) AdmAction("Elle kontrol et ve aktar",{
                    perform{
                        require(!dirty){"Önce değişiklikleri kaydedin."}
                        val binding=TeamAutomaticWork.resolve(ctx,session,row,Store.load(ctx),TeamCatalogSync.projectBindings(TeamApi(session)))
                        val worker=binding?.worker;val project=binding?.project
                        if(worker!=null&&project!=null)withContext(Dispatchers.IO){TeamImport.checkPendingWork(ctx,row,worker,project)}
                        val approved=TeamApi(session).json("/api/admin/entries/$id/approve","POST",JSONObject().put("revision",row.getInt("revision"))).getJSONObject("entry")
                        if(worker==null||project==null)onDone("Onaylandı. Werkbon eşleştirmesini Onaylı bölümünde tamamlayın.")
                        else {
                            val message=try{
                                val result=withContext(Dispatchers.IO){
                                    val latest=TeamAutomaticWork.resolve(ctx,session,approved,Store.load(ctx),TeamCatalogSync.projectBindings(TeamApi(session)))
                                    check(latest==binding){"Çalışan veya proje bağlantısı değişti."}
                                    TeamImport.work(ctx,approved,worker,project,requireExistingMatches=true)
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
            if(pending||imported)AdmAction("Düzeltmeye gönder",{decision="reject";reason=""},icon=Icons.Default.Edit,primary=false,enabled=!busy&&!dirty)
            AdmAction("Kaydı sil / iptal et",{decision="cancel";reason=""},icon=Icons.Default.Close,primary=false,enabled=!busy&&!dirty)
            if(decision.isNotBlank()){
                Text(if(decision=="cancel")"İptal edilen saatler aktarılmaz. Geçmiş ve fişler korunur." else "Çalışan açıklamayı görebilir ve saatleri yeniden gönderebilir.",style=MaterialTheme.typography.bodySmall)
                AdmField("Açıklama",reason,{reason=it},multiline=true)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    AdmAction("Vazgeç",{decision="";reason=""},Modifier.weight(1f),primary=false,enabled=!busy)
                    AdmAction(if(decision=="cancel")"İptali onayla" else "Gönder",{
                        perform{
                            require(reason.trim().length in 1..500){"Açıklama 1–500 karakter olmalı."}
                            val payload=JSONObject().put("revision",row.getInt("revision")).put("reason",reason.trim())
                            if(imported)TeamCorrectionSync.change(ctx,session,row,payload.put("action",decision))
                            else TeamApi(session).json("/api/admin/entries/$id/$decision","POST",payload)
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


/** Manager enters a missed shift for an explicitly selected account, without auto-approval. */
@Composable
internal fun TeamNewWorkSheet(session:TeamConnection,onDismiss:()->Unit,onDone:(String)->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val clientId=remember { "manager-"+UUID.randomUUID().toString() }
    var workerId by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(ReviewDraft(LocalDate.now().toString(),"",420,945,"45","")) }
    var users by remember { mutableStateOf<List<ReviewProject>>(emptyList()) }
    var projects by remember { mutableStateOf<List<ReviewProject>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var refresh by remember { mutableStateOf(0) }
    fun distinctLabels(rows:List<ReviewProject>)=rows.map { row->
        if(rows.count { it.label==row.label }>1) row.copy(label=row.label+" · "+row.id) else row
    }
    LaunchedEffect(session,refresh) {
        loading=true;error=""
        try {
            val api=TeamApi(session)
            val u=api.json("/api/admin/users").getJSONArray("users")
            users=distinctLabels((0 until u.length()).map { u.getJSONObject(it) }.filter { it.optBoolean("active") }.map {
                ReviewProject(TeamApi.id(it.getString("id")),it.optString("name")+" · "+it.optString("username"))
            })
            val p=api.json("/api/admin/entry-review-projects").getJSONArray("projects")
            projects=distinctLabels((0 until p.length()).map { p.getJSONObject(it) }.map {
                ReviewProject(TeamApi.id(it.getString("id")),listOf(it.optString("city"),it.optString("code"),it.optString("name"),it.optString("customerName")).filter { it.isNotBlank() }.joinToString(" · "))
            })
        } catch(e:CancellationException){throw e}
        catch(e:Exception){users=emptyList();projects=emptyList();error=e.message?:"Listeler alınamadı."}
        finally{loading=false}
    }
    AdmSheet("Çalışma ekle",{if(!busy)onDismiss()},"Yönetici girişi") {
        AdmCard {
            Text("Yeni kayıt çalışanın hesabına ve aktarım listesine eklenir. Fatura veya ödeme otomatik oluşmaz.",style=MaterialTheme.typography.bodySmall)
            if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(!loading&&(users.isEmpty()||projects.isEmpty())) {
                Text("Etkin çalışan hesabı ve proje gerekli.")
                AdmAction("Listeleri yenile",{refresh++},primary=false,enabled=!busy)
            }
            if(users.isNotEmpty()) Picker("Çalışan",users.singleOrNull { it.id==workerId }?.label.orEmpty(),users.map{it.label},{ label ->
                if(!busy)workerId=users.single{it.label==label}.id
            })
            Text("Çalışma günü",style=MaterialTheme.typography.labelMedium)
            AdmAction(draft.day,{
                val day=TeamImport.date(draft.day)
                DatePickerDialog(ctx,{_,y,m,d->draft=draft.copy(day=LocalDate.of(y,m+1,d).toString())},day.year,day.monthValue-1,day.dayOfMonth).show()
            },icon=Icons.Default.CalendarToday,primary=false,enabled=!busy)
            if(projects.isNotEmpty())Picker("Proje / müşteri",projects.singleOrNull { it.id==draft.project }?.label.orEmpty(),projects.map{it.label},{ label ->
                if(!busy)draft=draft.copy(project=projects.single{it.label==label}.id)
            })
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
            AdmAction("Çalışmayı ekle",{
                scope.launch {
                    if(busy)return@launch
                    busy=true;error=""
                    try {
                        require(users.any{it.id==workerId}&&projects.any{it.id==draft.project}){"Çalışan ve proje seçin."}
                        val payload=draft.payload(1).apply{remove("revision");put("workerId",workerId);put("clientId",clientId)}
                        TeamApi(session).json("/api/admin/entries","POST",payload)
                        onDone("Çalışma eklendi. Aktarım kontrolü yapılacak.")
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){error=e.message?:"Çalışma eklenemedi."}
                    finally{busy=false}
                }
            },icon=Icons.Default.Add,enabled=!busy&&!loading&&workerId.isNotBlank()&&draft.project.isNotBlank())
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
