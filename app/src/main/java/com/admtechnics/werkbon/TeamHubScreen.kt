package com.admtechnics.werkbon

import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.YearMonth
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import android.content.Intent
import android.net.Uri

/** Local payroll estimates are always based on locally stored hours, not unapproved remote entries. */
@Composable
internal fun TeamHubScreen(state: AppState, onChange: (AppState) -> Unit, initialSection:Int = -1,onQuickWork:(LocalDate)->Unit={}) {
    val ctx = LocalContext.current
    val workRevision by WeekStore.changes.collectAsState()
    val inboxRevision by TeamWorkInbox.changes.collectAsState()
    val decisionRevision by TeamLocalWorkAuthority.changes.collectAsState()
    val historyRevision by TeamHistoryDismissals.changes.collectAsState()
    val syncStatus by TeamForegroundSync.status.collectAsState()
    var section by rememberSaveable { mutableStateOf(if(initialSection==5)-1 else initialSection) }
    var plan by rememberSaveable{mutableStateOf(initialSection==5)}
    var refresh by remember{mutableStateOf(0)}
    val session=remember(refresh){runCatching{TeamCredentials.load(ctx)}.getOrNull()}
    var counts by remember(session,refresh){mutableStateOf<TeamOperationCounts?>(null)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(session,refresh,syncStatus.checkedAt){
        if(session!=null)counts=loadTeamCounts(session)
    }
    var monthly by rememberSaveable { mutableStateOf(false) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    var month by rememberSaveable(stateSaver = ReportMonthSaver) { mutableStateOf(YearMonth.from(mondayOf(year, week))) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val first=if(monthly)month.atDay(1) else mondayOf(year,week)
    val last=if(monthly)month.atEndOfMonth() else first.plusDays(6)
    var dateString by rememberSaveable{mutableStateOf(first.toString())}
    val selectedDay=runCatching{LocalDate.parse(dateString)}.getOrDefault(first).let{if(it<first||it>last)first else it}
    // The main scroll container stays mounted. Timewax switches only the
    // calendar region; record categories are opened in a compact bottom sheet.
    BackHandler(enabled = plan&&section==-1){plan=false}
    AdmScreen {
            val allWork = remember(state,workRevision) { reportWork(WeekStore.load(ctx)) }
            val work = if (monthly) allWork.filter { YearMonth.from(it.date) == month }
                else allWork.filter { it.year == year && it.week == week }
            val costs = datedWorkforceCosts(state, work)
            val finance=periodFinance(state,work,first,last)
            val contribution = contributionWork(state, work)
            val missing = reportMissing(state, contribution)
            if (monthly) ReportMonthPicker(month) { month = it }
            else AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
            AdmPeriodModeSwitch(monthly, { monthly = false }, {
                if (!monthly) month = YearMonth.from(mondayOf(year, week))
                monthly = true
            })
            AdmSummaryBand(expandToContent = true) {
                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Ekip durumu", color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TeamBandMetric("Aktif saha çalışanı", state.workers.count{it.isField(last)}.toString()+" kişi", Modifier.weight(1f))
                        TeamBandMetric("Kayıtlı çalışma", "${hoursText(work.sumOf { it.entry.hours() })} sa", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TeamBandMetric(if (missing.isEmpty()) "İşçilik cirosu" else "Kısmi ciro", money(contributionRevenue(state, contribution)), Modifier.weight(1f))
                        TeamBandMetric("ADM katkısı",if(missing.isEmpty()&&costs.missingWorkers.isEmpty())money(contributionRevenue(state, contribution)-costs.total) else "—",Modifier.weight(1f))
                    }
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
                AdmAction("Yenile",{refresh++;scope.launch{TeamForegroundSync.refresh(ctx,forcePublish=true)}},Modifier.weight(1f).testTag("team-portal-refresh"),Icons.Default.Refresh,primary=false)
                AdmAction("Ekip sayfası",{
                    session?.let{runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(it.url)))}}
                },Modifier.weight(1f).testTag("team-portal-link"),Icons.Default.Language,primary=false,enabled=session!=null)
            }
            Text("Telefonunuzdaki kayıtlı saatler ve tarihli saatlik ücretlerle hesaplanır; aktarılmamış saatler dahil değildir. İş tutarı KDV ve gider hariçtir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (costs.missingWorkers.isNotEmpty() || missing.isNotEmpty()) Text("Eksik ücret veya proje eşleşmesi var. Gösterilen toplamlar kısmi olabilir.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if(syncStatus.connected)Text(
                if(syncStatus.message.isNotBlank())syncStatus.message
                else if(syncStatus.waiting>0)"${syncStatus.waiting} kayıt eşleştirme bekliyor."
                else "Otomatik saat kontrolü etkin · 60 saniye",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            AdmSection("Ekip kayıtları",Icons.Default.Groups)
            val countsNow=counts
            val localIncoming=remember(session?.url,inboxRevision,decisionRevision,workRevision){
                session?.let{runCatching{TeamWorkInbox.pending(ctx,it.url).size}.getOrNull()}
            }
            val localApproved=allWork.count{it.entry.sourceId.startsWith("team:")}
            val incomingCount=localIncoming?.let{it+(countsNow?.incomingOther?:0)}?:countsNow?.incoming
            val returned=remember(countsNow,session?.url,historyRevision){
                session?.let{active->countsNow?.visibleReturned(ctx,active.url)}
            }
            val tiles=listOf(Triple("Gelen kayıtlar",incomingCount,0),Triple("Onaylı",localApproved+(countsNow?.importedReceipts?:0),1),Triple("Eksikler",countsNow?.missing,2),
                Triple("İzinler",countsNow?.leaves,3),Triple("İade / iptal",returned,7),
                Triple("İmzalar",work.filter{customerForProject(state,it.entry.project)?.workflow?.signatureRequired==true}.map{Triple(it.year,it.week,it.entry.project)}.distinct().size,6))
            repeat(2){r->
                Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    tiles.drop(r*3).take(3).forEach{(label,count,target)->
                        Surface(onClick={section=target},modifier=Modifier.weight(1f).fillMaxHeight().testTag("team-records-$target"),shape=androidx.compose.foundation.shape.RoundedCornerShape(11.dp),
                            color=MaterialTheme.colorScheme.surface,border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
                            Column(Modifier.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(count?.toString()?:"—",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
                                Text(label,style=MaterialTheme.typography.labelSmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                }
            }
            Text("Gelen saatler ve kayıtlı ekip saatleri telefondan sayılır. Fişler ve diğer portal bildirimleri bağlantı varsa eklenir. İmzalar: seçili dönem. — doğrulanmadı.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                AdmAction("Ekip takvimi",{plan=false},Modifier.weight(1f).fillMaxHeight().testTag("team-calendar-actual"),Icons.Default.CalendarToday,primary=!plan)
                AdmAction("Timewax",{plan=true},Modifier.weight(1f).fillMaxHeight().testTag("team-calendar-timewax"),Icons.Default.CalendarMonth,primary=plan)
            }
            if(plan)TeamTimewaxStatusPanel(session,showPlanning=true,
                currentWorkers=state.workers.filter{it.profile.active}.map{it.name}.toSet(),periodFirst=first,periodLast=last)
            else TeamActualPeriodCalendar(state,work,first,last,monthly,selectedDay,{dateString=it.toString()},refresh)
            AdmAction("Çalışma ekle",{onQuickWork(selectedDay)},icon=Icons.Default.Add,enabled=state.projects.any{!it.archived}&&state.workers.any{it.isField(selectedDay)})
            AdmSection("Son hareketler",Icons.Default.History)
            AdmCard(padding=0.dp){
                val latest=allWork.sortedByDescending{it.date}.take(5)
                if(latest.isEmpty())AdmEmpty("Henüz çalışma yok","Gerçek kayıtlar burada görünür.",Icons.Default.History)
                else latest.forEachIndexed{i,row->
                    AdmListRow(row.entry.worker,row.entry.project+" · "+row.date+" · "+hoursText(row.entry.hours())+" sa",Icons.Default.Schedule)
                    if(i<latest.lastIndex)AdmDivider()
                }
                Text("Son kayıtlı çalışma tarihleri",modifier=Modifier.padding(10.dp),style=MaterialTheme.typography.labelSmall)
            }
            AdmSection("Çalışanlar", Icons.Default.Groups)
            val names=currentWorkerNames(state)
            if (names.isEmpty()) AdmEmpty("Henüz çalışan yok", "Ayarlar → Çalışanlar bölümünden ekleyin.", Icons.Default.Groups)
            else AdmCard(padding = 0.dp) {
                names.forEachIndexed { index, name ->
                    val rows = work.filter { it.entry.worker == name }
                    val pay=workerPayDisplay(state,name,costs,finance,last)
                    val hours = r2(rows.sumOf { it.entry.hours() })
                    val projectCount = rows.map { it.entry.project }.distinct().size
                    if (index > 0) AdmDivider()
                    AdmListRow(name, "${hoursText(hours)} sa · $projectCount proje · ${pay.description}", Icons.Default.PersonOutline,
                        trailing = {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(pay.amount?.let(::money)?:"—",color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
                                Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp))
                            }
                        }, onClick = { selected = name })
                }
            }
            selected?.let { name ->
                val rows = work.filter { it.entry.worker == name }
                val pay=workerPayDisplay(state,name,costs,finance,last)
                val hours = r2(rows.sumOf { it.entry.hours() })
                AdmSheet(name, { selected = null }, if (monthly) "${reportMonths[month.monthValue - 1]} ${month.year}" else "$year · Hafta $week") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AdmStat("Çalışma", "${hoursText(hours)} sa", Icons.Default.Schedule, Modifier.weight(1f))
                        AdmStat(if(pay.role==WorkerPayKind.OWNER)"Sabit maaş karşılığı" else "Saatlik ödeme",pay.amount?.let(::money)?:"—",Icons.Default.Payments,Modifier.weight(1f))
                    }
                    if (rows.isEmpty()) AdmEmpty("Bu dönemde çalışma yok", "Başka bir hafta veya ay seçebilirsiniz.", Icons.Default.EventNote)
                    else {
                        ReportTotalsList("Projeler", rows.groupBy { it.entry.project }.mapValues { it.value.sumOf { row -> row.entry.hours() } }, Icons.Default.FolderOpen)
                        AdmSection("Çalışma günleri", Icons.Default.CalendarToday)
                        GroupedWorkDays(rows)
                    }
                    val first = if (monthly) month.atDay(1) else mondayOf(year, week)
                    val last = if (monthly) month.atEndOfMonth() else first.plusDays(6)
                    TeamWorkerHistory(name, first, last)
                }
            }
            if(section>=0){
                val title=when(section){
                    0->"Gelen kayıtlar"
                    1->"Onaylı kayıtlar"
                    2->"Eksikler"
                    3->"İzin talepleri"
                    6->"İmzalar"
                    7->"İade / iptal"
                    else->"Ekip kayıtları"
                }
                key(section){
                    AdmSheet(title,{section=-1;refresh++},"Ekip"){
                        if(section==6)TeamSignatureOverview(state,first,last)
                        else TeamSettings(state,initialPage=if(section==7)5 else section,initialHistory=false,compactRecords=true)
                    }
                }
            }
    }
}

@Composable
private fun TeamBandMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .8f), style = MaterialTheme.typography.labelSmall)
        Text(value, color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
