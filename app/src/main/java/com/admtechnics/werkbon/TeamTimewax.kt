package com.admtechnics.werkbon

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth

internal data class TimewaxAccount(val id:String,val name:String,val active:Boolean,val configured:Boolean,val enabled:Boolean,val sourceChanged:Boolean,val observationAvailable:Boolean=false){
    val available get()=active&&configured&&enabled&&!sourceChanged
    val statusText get()=when{
        !active->"Hesap kapalı"
        !configured&&enabled->"İzin seçili · plan kaynağı bekleniyor"
        !configured->"Plan kaynağı tanımlanmamış"
        sourceChanged->"Kaynak değişti · yeniden onay gerekli"
        !enabled->"Erişim kapalı"
        observationAvailable->"Kısmi Timewax planı · salt okunur"
        else->"Salt okunur erişim açık"
    }
    companion object{
        fun parse(json:JSONObject):List<TimewaxAccount>{
            val rows=json.getJSONArray("accounts")
            require(rows.length()<=100)
            val result=(0 until rows.length()).map{i->
                val row=rows.getJSONObject(i)
                val id=row.getString("id")
                require(id.matches(Regex("[a-f0-9]{32}")))
                TimewaxAccount(id,row.getString("name"),row.getBoolean("active"),row.getBoolean("configured"),row.getBoolean("enabled"),row.getBoolean("sourceChanged"),row.opt("observationAvailable")==true)
            }
            require(result.map{it.id}.distinct().size==result.size)
            return result
        }
    }
}

internal data class TimewaxAccessSnapshot(val configured:Boolean,val accounts:List<TimewaxAccount>,val mode:String="unconfigured"){
    val available get()=if(configured)accounts.filter{it.available} else emptyList()
    companion object{
        fun parse(json:JSONObject):TimewaxAccessSnapshot=
            TimewaxAccessSnapshot(json.getBoolean("configured"),TimewaxAccount.parse(json),json.optString("mode","unconfigured"))
    }
}

/** Show only active employees in the APK registry, with an exact verified source link. */
internal fun currentTimewaxIds(currentWorkers:Set<String>,users:List<JSONObject>):Set<String> =
    currentWorkers.mapNotNull{name->
        users.singleOrNull{it.optString("apkSourceWorker")==name&&it.optBoolean("active")}
            ?.optString("id")?.takeIf{id->id.matches(Regex("[a-f0-9]{32}"))&&users.count{it.optString("id")==id}==1}
    }.toSet()

/** Permission controls remain visible even when the provider is unavailable.
 * A missing permission or failed connection is never shown as an empty plan. */
@Composable
internal fun TeamTimewaxStatusPanel(session:TeamConnection?,showPlanning:Boolean=false,currentWorkers:Set<String>?=null,
    periodFirst:LocalDate?=null,periodLast:LocalDate?=null){
    var reload by remember(session){mutableStateOf(0)}
    var snapshot by remember(session,reload,currentWorkers){mutableStateOf<TimewaxAccessSnapshot?>(null)}
    var loading by remember(session,reload){mutableStateOf(session!=null)}
    var error by remember(session,reload){mutableStateOf("")}
    var edit by remember(session){mutableStateOf(false)}
    var pilot by remember(session){mutableStateOf(false)}
    var editingUser by remember(session){mutableStateOf<String?>(null)}
    val today=LocalDate.now()
    var year by rememberSaveable{mutableStateOf(today.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR))}
    var week by rememberSaveable{mutableStateOf(today.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR))}
    LaunchedEffect(session,reload,currentWorkers){
        if(session==null)return@LaunchedEffect
        loading=true;error=""
        try{
            val api=TeamApi(session)
            val data=TimewaxAccessSnapshot.parse(api.json("/api/admin/timewax-access"))
            snapshot=if(currentWorkers==null)data else {
                val rows=api.json("/api/admin/users").getJSONArray("users")
                val ids=currentTimewaxIds(currentWorkers,(0 until rows.length()).map{rows.getJSONObject(it)})
                data.copy(accounts=data.accounts.filter{it.id in ids&&it.active})
            }
        }
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message?:"Timewax durumu doğrulanamadı."}
        finally{loading=false}
    }
    AdmCard{
        AdmSection("Timewax · Salt okunur planlama",Icons.Default.CalendarToday)
        Text("Timewax planları, ADM gerçek saatleri, maaşlar ve faturalar birbirinden ayrıdır.",style=MaterialTheme.typography.bodySmall)
        Text(when{
            session==null->"Ekip bağlantısı kurulmamış."
            loading->"Kaynak ve çalışan izinleri kontrol ediliyor…"
            error.isNotBlank()->"Timewax bağlantısı doğrulanamadı."
            snapshot?.configured!=true->"Sunucuda Timewax plan kaynağı henüz tanımlı değil."
            snapshot?.available.orEmpty().isEmpty()->"Yetkili ve etkin plan kaynağı yok."
            snapshot?.available.orEmpty().any{it.observationAvailable}->"Kısmi tarayıcı planları · canlı eşitleme değil · "+snapshot?.available.orEmpty().size+" yetkili hesap."
            snapshot?.mode=="browser-pilot"->"İncelenmiş tarayıcı pilotu · canlı eşitleme değil · "+snapshot?.available.orEmpty().size+" yetkili hesap."
            else->"Kaynak tanımlı · "+snapshot?.available.orEmpty().size+" yetkili hesap. Gerçek plan okuma ayrıca doğrulanır."
        },style=MaterialTheme.typography.bodySmall)
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        AdmAction("Timewax erişimleri",{editingUser=null;edit=true},icon=Icons.Default.Groups,enabled=session!=null&&!loading&&snapshot?.accounts?.isNotEmpty()==true)
        if(snapshot?.mode=="browser-pilot"&&snapshot?.available.orEmpty().isNotEmpty())
            AdmAction("İncelenmiş Timewax planı aktar",{pilot=true},icon=Icons.Default.CalendarToday,primary=false,enabled=session!=null&&!loading)
        AdmAction("Bağlantı durumunu yenile",{reload++},icon=Icons.Default.Refresh,primary=false,enabled=session!=null&&!loading)
        if(session==null)Text("Ayarlar → Bağlantılar → Ekip portalı üzerinden bağlanın. Yetki verilmeden plan gösterilmez.",style=MaterialTheme.typography.bodySmall)
    }
    snapshot?.let{data->
        if(showPlanning&&session!=null&&data.available.isNotEmpty()){
            if(periodFirst==null)AdmWeekPicker(year,week){y,w->year=y;week=w}
            val first=periodFirst?:mondayOf(year,week)
            TeamTimewaxCalendar(session,data.available,first,periodLast?:first.plusDays(6))
        }
        AdmCard{
            AdmSection("Çalışan erişim durumu",Icons.Default.PersonOutline)
            val accounts=data.accounts.filter{it.active}
            if(accounts.isEmpty())Text("Henüz yönetilebilir hesap yok.",style=MaterialTheme.typography.bodySmall)
            else accounts.forEachIndexed{i,a->
                AdmListRow(a.name,a.statusText,Icons.Default.PersonOutline,onClick={editingUser=a.id;edit=true})
                if(i<accounts.lastIndex)AdmDivider()
            }
        }
    }
    if(pilot&&session!=null&&snapshot?.mode=="browser-pilot"&&snapshot?.available.orEmpty().isNotEmpty())
        TeamTimewaxPilotSheet(session,snapshot!!.available,{pilot=false},{pilot=false;reload++})
    if(edit&&session!=null)TeamTimewaxAccessEditor(session,{edit=false},{edit=false;reload++},onlyUserId=editingUser,
        allowedUserIds=if(currentWorkers==null)null else snapshot?.accounts.orEmpty().map{it.id}.toSet())
}

/** The actual access editor is shared with UI regression tests. Production
 * uses only the authenticated existing portal, never a separate permission store. */
internal interface TimewaxAccessTransport{
    suspend fun load():JSONObject
    suspend fun save(changes:JSONArray):JSONObject
}
@Composable
internal fun TeamTimewaxAccessEditor(session:TeamConnection,onDismiss:()->Unit,onSaved:(String)->Unit,onlyUserId:String?=null,allowedUserIds:Set<String>?=null){
    val ctx=LocalContext.current
    val transport=remember(session,ctx){
        object:TimewaxAccessTransport{
            private val api=TeamApi(session)
            private fun requireCurrent(){
                check(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti. Erişim ekranını yeniden açın."}
            }
            override suspend fun load():JSONObject{
                requireCurrent()
                return api.json("/api/admin/timewax-access").also{requireCurrent()}
            }
            override suspend fun save(changes:JSONArray):JSONObject{
                requireCurrent()
                return api.json("/api/admin/timewax-access","PUT",JSONObject().put("changes",changes)).also{requireCurrent()}
            }
        }
    }
    TeamTimewaxAccessEditor(transport,onDismiss,onSaved,onlyUserId,allowedUserIds)
}
@Composable
internal fun TeamTimewaxAccessEditor(transport:TimewaxAccessTransport,onDismiss:()->Unit,onSaved:(String)->Unit,
    onlyUserId:String?=null,allowedUserIds:Set<String>?=null){
    val scope=rememberCoroutineScope()
    var accounts by remember(transport,onlyUserId,allowedUserIds){mutableStateOf<List<TimewaxAccount>?>(null)}
    var draft by remember(transport,onlyUserId,allowedUserIds){mutableStateOf<Map<String,Boolean>>(emptyMap())}
    var loading by remember(transport,onlyUserId,allowedUserIds){mutableStateOf(true)}
    var saving by remember(transport,onlyUserId,allowedUserIds){mutableStateOf(false)}
    var configured by remember(transport,onlyUserId,allowedUserIds){mutableStateOf(false)}
    var reload by remember(transport,onlyUserId,allowedUserIds){mutableStateOf(0)}
    var error by remember(transport,onlyUserId,allowedUserIds){mutableStateOf("")}
    LaunchedEffect(transport,onlyUserId,allowedUserIds,reload){
        loading=true;error="";accounts=null;draft=emptyMap()
        try{
            val data=transport.load()
            configured=data.getBoolean("configured")
            accounts=TimewaxAccount.parse(data).filter{it.active&&(onlyUserId==null||it.id==onlyUserId)&&(allowedUserIds==null||it.id in allowedUserIds)}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message?:"Timewax ayarları alınamadı."}
        finally{loading=false}
    }
    AdmSheet("Timewax erişimleri",{if(!saving)onDismiss()},"Planlama · Salt okunur"){
        AdmCard{
            Text("Çalışanın adına veya kutusuna dokunun, ardından Kaydet’e basın. İzin seçimi plan kaynağından bağımsız kaydedilir.",style=MaterialTheme.typography.bodySmall)
            Text("Her çalışan yalnızca sunucuda kendisine eşleştirilen ve doğrulanan plan kaynağını görebilir.",style=MaterialTheme.typography.bodySmall)
            Text("Planlanan saatler Werkbon saatlerine, ücretlere veya faturalara aktarılmaz.",style=MaterialTheme.typography.bodySmall)
            if(!loading&&!configured)Text("Sunucuda doğrulanmış Timewax bağlantısı henüz tanımlı değil.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        }
        if(loading||saving)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank()){
            Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            AdmAction("Listeyi yenile",{reload++},icon=Icons.Default.Refresh,primary=false,enabled=!saving&&!loading)
        }
        accounts?.let{list->
            AdmCard{
                AdmSection("Hesaplara göre erişim",Icons.Default.CalendarToday)
                if(list.isEmpty())Text(if(onlyUserId==null)"Henüz web hesabı yok." else "Bu hesap Timewax için yönetilebilir listede bulunamadı.",style=MaterialTheme.typography.bodySmall)
                list.forEachIndexed{index,a->
                    val checked=draft[a.id]?:if(a.configured)a.available else a.enabled
                    val selectable=!saving&&!loading&&a.active
                    // One toggle target covers both the visible checkbox and name.
                    // A passive child checkbox must not consume the parent's touch.
                    Row(Modifier.fillMaxWidth().heightIn(min=56.dp)
                        .testTag("timewax-access-"+a.id)
                        .toggleable(checked,enabled=selectable,role=Role.Checkbox,onValueChange={draft=draft+(a.id to it)})
                        .padding(vertical=4.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Checkbox(checked=checked,onCheckedChange=null,enabled=selectable)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)){
                            Text(a.name,style=MaterialTheme.typography.titleSmall)
                            Text(when{
                                !a.active->"Hesap kapalı"
                                !a.configured&&checked->"İzin seçildi · plan kaynağı bekleniyor"
                                !a.configured->"Plan kaynağı bekleniyor"
                                a.configured&&a.sourceChanged&&checked->"Yeni kaynak seçildi · kaydet"
                                a.sourceChanged->"Kaynak değişti · yeniden onay gerekli"
                                checked&&!a.enabled->"İzin seçildi · kaydet"
                                checked->"Salt okunur erişim açık"
                                else->"Erişim kapalı"
                            },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if(a.enabled&&(!a.configured||!a.active||a.sourceChanged)){
                        TextButton(onClick={draft=draft+(a.id to false)},enabled=!saving){Text("Eski izni kaldır")}
                    }
                    if(index<list.lastIndex)AdmDivider()
                }
            }
            val changes=list.mapNotNull{a->
                val chosen=draft[a.id]?:return@mapNotNull null
                if(chosen==a.enabled&&!(chosen&&a.configured&&a.sourceChanged))return@mapNotNull null
                JSONObject().put("userId",a.id).put("enabled",chosen).put("expectedEnabled",a.enabled)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                AdmAction("Vazgeç",onDismiss,Modifier.weight(1f),primary=false,enabled=!saving)
                AdmAction("Kaydet",{
                    if(!saving&&changes.isNotEmpty()){
                        saving=true;error=""
                        scope.launch{
                        try{
                            fun verified(data:JSONObject):TimewaxAccessSnapshot{
                                val snapshot=TimewaxAccessSnapshot.parse(data)
                                val updated=snapshot.accounts.filter{it.active&&(onlyUserId==null||it.id==onlyUserId)&&(allowedUserIds==null||it.id in allowedUserIds)}
                                require(changes.all{change->
                                    val a=updated.singleOrNull{it.id==change.getString("userId")}
                                    a!=null&&a.enabled==change.getBoolean("enabled")&&(!a.enabled||a.available||!a.configured)
                                }){"Timewax erişimi doğrulanamadı; listeyi yenileyin."}
                                return snapshot.copy(accounts=updated)
                            }
                            verified(transport.save(JSONArray(changes)))
                            // Verify the stored server values, not just the local draft or PUT response.
                            val stored=verified(transport.load())
                            configured=stored.configured
                            accounts=stored.accounts
                            draft=emptyMap()
                            onSaved("Timewax erişimleri güncellendi.")
                        }catch(e:CancellationException){throw e}
                        catch(e:Exception){error=e.message?:"Erişimler kaydedilemedi."}
                        finally{saving=false}
                        }
                    }
                },Modifier.weight(1f).testTag("timewax-save"),Icons.Default.Check,enabled=!saving&&!loading&&changes.isNotEmpty())
            }
        }
    }
}

internal data class TimewaxBooking(val title:String,val start:LocalDate,val end:LocalDate,val endAt:LocalDate,val startTime:String?,val endTime:String?,val allDay:Boolean,val dateOnly:Boolean=false,val observation:TimewaxObservationMeta?=null){
    fun on(day:LocalDate)=!day.isBefore(start)&&!day.isAfter(end)
    val period get()=if(dateOnly)"$start · Saat bilgisi yok" else if(allDay){if(start==end)"$start · Tüm gün" else "$start – $end · Tüm gün"}
        else if(start==endAt)"$start · $startTime – $endTime" else "$start $startTime – $endAt $endTime"
    companion object{
        fun parse(json:JSONObject,first:LocalDate,last:LocalDate):List<TimewaxBooking>{
            require(json.optString("mode")!="browser-observation"&&json.getString("source")=="Timewax"&&json.getString("start")==first.toString()&&json.getString("end")==last.toString())
            val items=json.getJSONArray("events")
            require(items.length()<=500)
            return (0 until items.length()).map{i->
                val row=items.getJSONObject(i)
                val a=LocalDate.parse(row.getString("startDate"));val b=LocalDate.parse(row.getString("endDate"))
                val c=LocalDate.parse(row.getString("endAtDate"));val title=row.getString("title")
                val allDay=row.getBoolean("allDay")
                val start=if(row.isNull("startTime"))null else row.getString("startTime")
                val end=if(row.isNull("endTime"))null else row.getString("endTime")
                require(title.isNotBlank()&&title.length<=200&&b>=a&&c>=b&&b>=first&&a<=last)
                require(if(allDay)start==null&&end==null&&c==b else start?.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))==true&&end?.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))==true)
                val dateOnly=row.optBoolean("dateOnly",false)
                require(if(json.optString("mode")=="browser-pilot")dateOnly&&allDay&&a==b else !dateOnly)
                TimewaxBooking(title,a,b,c,start,end,allDay,dateOnly)
            }
        }
    }
}

@Composable
internal fun TeamTimewaxCalendar(session:TeamConnection,accounts:List<TimewaxAccount>,periodFirst:LocalDate?=null,periodLast:LocalDate?=null,
    loadPlan:suspend (String)->JSONObject={TeamApi(session).json(it)}){
    require(accounts.isNotEmpty())
    var workerId by rememberSaveable{mutableStateOf(accounts.first().id)}
    val account=accounts.firstOrNull{it.id==workerId}?:accounts.first()
    val labels=accounts.map{a->if(accounts.count{it.name==a.name}>1)a.name+" · "+a.id.takeLast(6) else a.name}
    var month by rememberSaveable(stateSaver=ReportMonthSaver){mutableStateOf(YearMonth.now())}
    var reload by remember{mutableStateOf(0)}
    val first=periodFirst?:month.atDay(1);val last=periodLast?:month.atEndOfMonth()
    require(!last.isBefore(first)&&java.time.temporal.ChronoUnit.DAYS.between(first,last)<=34)
    var bookings by remember(session,account.id,account.observationAvailable,first,last,reload){mutableStateOf<List<TimewaxBooking>?>(null)}
    var loading by remember(session,account.id,account.observationAvailable,first,last,reload){mutableStateOf(true)}
    var error by remember(session,account.id,account.observationAvailable,first,last,reload){mutableStateOf("")}
    var selected by remember(session,account.id,account.observationAvailable,first,last,reload){mutableStateOf<LocalDate?>(null)}
    var fetchedAt by remember(session,account.id,account.observationAvailable,first,last,reload){mutableStateOf<String?>(null)}
    var pilotMode by remember(session,account.id,account.observationAvailable,first,last,reload){mutableStateOf(false)}
    var observation by remember(session,account.id,account.observationAvailable,first,last,reload){mutableStateOf<TimewaxObservationView?>(null)}
    LaunchedEffect(session,account.id,account.observationAvailable,first,last,reload){
        try{
            val data=loadPlan(timewaxPlanningPath(account,first,last))
            if(account.observationAvailable){
                val view=TimewaxObservationView.parse(data,first,last)
                observation=view
                fetchedAt=view.fetchedAt?.let(::timewaxStampLabel)
                bookings=view.bookings
            }else{
                bookings=TimewaxBooking.parse(data,first,last)
                pilotMode=data.optString("mode")=="browser-pilot"
                fetchedAt=runCatching{timewaxStampLabel(java.time.Instant.parse(data.getString("fetchedAt")))}.getOrNull()
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){bookings=null;observation=null;fetchedAt=null;error=e.message?:"Timewax planı alınamadı."}
        finally{loading=false}
    }
    Picker("Timewax çalışanı",labels[accounts.indexOf(account)],labels,{label->workerId=accounts[labels.indexOf(label)].id})
    if(periodFirst==null)ReportMonthPicker(month){month=it}
    AdmCard{
        AdmSection("Timewax · Salt okunur",Icons.Default.CalendarToday)
        Text("FVDL planı değişebilir. Gerçek çalışma saatlerini ADM Takvimi’nden yönet.",style=MaterialTheme.typography.bodySmall)
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        if(account.observationAvailable){
            Text("Kısmi Timewax okuması · canlı eşitleme değil. Eksik satırlar iptal veya boş gün anlamına gelmez; saat bilgisi yok.",style=MaterialTheme.typography.bodySmall)
            if(observation!=null&&fetchedAt==null)Text("Henüz doğrulanmış plan gözlemi yok.",style=MaterialTheme.typography.bodySmall)
            if(periodFirst==null)Text("? = henüz doğrulanmadı · Kısmi = eksik olabilir · Eski = güncel değil",style=MaterialTheme.typography.bodySmall)
        }else if(pilotMode)Text("İncelenmiş tarayıcı planı · canlı eşitleme değil. Planlanan saatler bilinmiyor.",style=MaterialTheme.typography.bodySmall)
        fetchedAt?.let{Text((if(pilotMode)"En eski plan kaydı: " else "Son başarılı plan okuma: ")+it,style=MaterialTheme.typography.bodySmall)}
        AdmAction("Yenile",{reload++},icon=Icons.Default.Refresh,primary=false,enabled=!loading)
    }
    bookings?.let{rows->
        if(java.time.temporal.ChronoUnit.DAYS.between(first,last)==6L)AdmCard(padding=0.dp){
            (0..6).forEach{i->
                val day=first.plusDays(i.toLong());val items=rows.filter{it.on(day)}
                val coverage=observation?.days?.get(day)
                val labels=items.joinToString(" · "){r->r.title+(r.observation?.warning?.takeIf{it.isNotBlank()}?.let{" · "+it}?:"")}
                val subtitle=if(coverage!=null)listOf(coverage.label(items.isEmpty()),labels).filter{it.isNotBlank()}.joinToString(" · ") else labels.ifBlank{"Plan yok"}
                AdmListRow(dayTr[day.dayOfWeek.value-1]+" · "+day.toString(),subtitle,
                    Icons.Default.CalendarToday,modifier=Modifier.testTag("timewax-day-"+day),onClick={selected=day})
                if(i<6)AdmDivider()
            }
        }else AdmCard(padding=8.dp){
            Row(Modifier.fillMaxWidth()){
                listOf("Pzt","Sal","Çar","Per","Cum","Cmt","Paz").forEach{label->
                    Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Text(label,style=MaterialTheme.typography.labelSmall)}
                }
            }
            val offset=first.dayOfWeek.value-1
            val dayCount=java.time.temporal.ChronoUnit.DAYS.between(first,last).toInt()+1
            repeat((offset+dayCount+6)/7){week->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)){
                    repeat(7){col->
                        val n=week*7+col-offset+1
                        if(n !in 1..dayCount)Spacer(Modifier.weight(1f).height(72.dp))
                        else{
                            val day=first.plusDays((n-1).toLong());val count=rows.count{it.on(day)}
                            val coverage=observation?.days?.get(day)
                            Surface(Modifier.weight(1f).heightIn(min=72.dp).testTag("timewax-day-"+day).clickable{selected=day},
                                shape=RoundedCornerShape(8.dp),
                                color=if(count>0)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                border=BorderStroke(if(day==LocalDate.now())2.dp else 1.dp,if(day==LocalDate.now())MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)){
                                Column(Modifier.padding(3.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                    Text(day.dayOfMonth.toString(),style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold)
                                    if(count>0)Text("$count plan",fontSize=9.sp,color=MaterialTheme.colorScheme.primary)
                                    coverage?.let{Text(it.compact,fontSize=9.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                                }
                            }
                        }
                    }
                }
            }
        }
        AdmCard{
            AdmSection(if(observation!=null)"Görülen planlar" else "Planlanan işler",Icons.Default.Schedule)
            if(rows.isEmpty())Text(if(observation!=null)"Bu dönem plan doğrulanmadı; boş gün anlamına gelmez." else "Bu dönem plan kaydı yok.",style=MaterialTheme.typography.bodySmall)
            else rows.forEach{r->
                val warning=r.observation?.warning.orEmpty()
                AdmListRow(r.title,listOf(warning,r.period).filter{it.isNotBlank()}.joinToString(" · "),Icons.Default.CalendarToday,onClick=if(observation!=null){{selected=r.start}} else null)
            }
        }
        selected?.let{day->
            AdmSheet(day.toString(),{selected=null},"Timewax · Salt okunur"){
                val items=rows.filter{it.on(day)}
                val coverage=observation?.days?.get(day)
                if(coverage!=null){
                    Text(coverage.label(items.isEmpty()),style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("timewax-coverage"))
                    coverage.lastObservedAt?.let{Text("Son okuma: "+timewaxStampLabel(it),style=MaterialTheme.typography.bodySmall)}
                    items.forEach{r->
                        AdmCard{
                            Text(r.title,style=MaterialTheme.typography.titleSmall,modifier=Modifier.testTag("timewax-observation-title"))
                            Text(r.period,style=MaterialTheme.typography.bodySmall)
                            r.observation?.let{meta->
                                Text(meta.seenLabel,style=MaterialTheme.typography.bodySmall)
                                if(meta.warning.isNotBlank())Text(meta.warning,color=MaterialTheme.colorScheme.onSurfaceVariant,
                                    style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("timewax-observation-warning"))
                            }
                        }
                    }
                }else if(items.isEmpty())Text("Bu gün plan kaydı yok.")
                else items.forEach{r->AdmListRow(r.title,r.period,Icons.Default.CalendarToday)}
            }
        }
    }
}
