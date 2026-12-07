package com.admtechnics.werkbon

import androidx.activity.compose.BackHandler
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
    val syncStatus by TeamForegroundSync.status.collectAsState()
    var section by rememberSaveable { mutableStateOf(if(initialSection==5)-1 else initialSection) }
    var plan by rememberSaveable{mutableStateOf(initialSection==5)}
    var refresh by remember{mutableStateOf(0)}
    val session=remember(refresh){runCatching{TeamCredentials.load(ctx)}.getOrNull()}
    var counts by remember(session,refresh){mutableStateOf<TeamOperationCounts?>(null)}
    var accounts by remember(session,refresh){mutableStateOf<List<TimewaxAccount>?>(null)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(session,refresh,section,syncStatus.checkedAt){
        if(session!=null&&section==-1){
            counts=loadTeamCounts(session)
            accounts=try{TimewaxAccount.parse(TeamApi(session).json("/api/admin/timewax-access")).filter{it.available}}
            catch(e:CancellationException){throw e}catch(_:Exception){null}
        }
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
    BackHandler(enabled = section != -1) { section = -1;refresh++ }

    AdmScreen {
        if (section >= 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { section = -1;refresh++ }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Ekip ana sayfası", tint = MaterialTheme.colorScheme.primary)
                }
                Text(when(section) {
                    0 -> "Gelen kayıtlar"
                    3 -> "İzin talepleri"
                    1 -> "Aktarılan kayıtlar"
                    2 -> "Eksikler"
                    6 -> "İmzalar"
                    7 -> "İade / iptal"
                    5 -> "Ekip takvimi"
                    else -> "Gelen kayıtlar"
                }, style = MaterialTheme.typography.titleMedium)
            }
            when (section) {
                5 -> TeamCalendarPanel(state)
                6 -> TeamSignatureOverview(state,first,last)
                else -> TeamSettings(state, initialPage = if(section==7)5 else section,initialHistory=section==1)
            }
        } else {
            // Leaving the server pane disposes this snapshot; reopening shows newly imported work.
            val allWork = remember(state,workRevision) { reportWork(WeekStore.load(ctx)) }
            val work = if (monthly) allWork.filter { YearMonth.from(it.date) == month }
                else allWork.filter { it.year == year && it.week == week }
            val costs = datedWorkforceCosts(state, work)
            val missing = reportMissing(state, work)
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
                        TeamBandMetric("Aktif saha çalışanı", state.workers.count{WorkerPay.kind(it,last).field}.toString()+" kişi", Modifier.weight(1f))
                        TeamBandMetric("Kayıtlı çalışma", "${hoursText(work.sumOf { it.entry.hours() })} sa", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TeamBandMetric(if (missing.isEmpty()) "İşçilik cirosu" else "Kısmi ciro", money(reportAmount(state,work)), Modifier.weight(1f))
                        TeamBandMetric("ADM katkısı",if(missing.isEmpty()&&costs.missingWorkers.isEmpty())money(reportAmount(state,work)-costs.total) else "—",Modifier.weight(1f))
                    }
                }
            }
            Text("Telefonunuzdaki kayıtlı saatler ve tarihli saatlik ücretlerle hesaplanır; aktarılmamış saatler dahil değildir. İş tutarı KDV ve gider hariçtir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (costs.missingWorkers.isNotEmpty() || missing.isNotEmpty()) Text("Eksik ücret veya proje eşleşmesi var. Gösterilen toplamlar kısmi olabilir.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if(syncStatus.connected)Text(
                if(syncStatus.message.isNotBlank())syncStatus.message
                else if(syncStatus.waiting>0)"${syncStatus.waiting} kayıt eşleştirme bekliyor."
                else "Otomatik saat kontrolü etkin · 60 saniye",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                AdmAction("Ekip takvimi",{plan=false},Modifier.weight(1f).fillMaxHeight(),Icons.Default.CalendarToday,primary=!plan)
                AdmAction("Timewax",{plan=true},Modifier.weight(1f).fillMaxHeight(),Icons.Default.CalendarMonth,primary=plan)
            }
            if(plan){
                val available=accounts
                if(session!=null&&available!=null&&available.isNotEmpty())TeamTimewaxCalendar(session,available,first,last)
                else AdmCard{
                    AdmSection("Timewax · Salt okunur",Icons.Default.CalendarToday)
                    Text(if(session==null)"Ekip bağlantısı kurulmamış." else if(available==null)"Plan kaynağı henüz doğrulanmadı." else "Yetkilendirilmiş Timewax kaynağı yok.",style=MaterialTheme.typography.bodySmall)
                    Text("Gerçek saatler ve planlar birbirinden ayrıdır.",style=MaterialTheme.typography.bodySmall)
                }
            }else TeamActualPeriodCalendar(state,work,first,last,monthly,selectedDay,{dateString=it.toString()},refresh)
            AdmSection("Ekip kayıtları",Icons.Default.Groups)
            val countsNow=counts
            val tiles=listOf(Triple("Gelen kayıtlar",countsNow?.incoming,0),Triple("Aktarılan",countsNow?.imported,1),Triple("Eksikler",countsNow?.missing,2),
                Triple("İzinler",countsNow?.leaves,3),Triple("İade / iptal",countsNow?.returned,7),
                Triple("İmzalar",work.filter{customerForProject(state,it.entry.project)?.workflow?.signatureRequired==true}.map{Triple(it.year,it.week,it.entry.project)}.distinct().size,6))
            repeat(2){r->
                Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    tiles.drop(r*3).take(3).forEach{(label,count,target)->
                        Surface(onClick={section=target},modifier=Modifier.weight(1f).fillMaxHeight(),shape=androidx.compose.foundation.shape.RoundedCornerShape(11.dp),
                            color=MaterialTheme.colorScheme.surface,border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
                            Column(Modifier.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(count?.toString()?:"—",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
                                Text(label,style=MaterialTheme.typography.labelSmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                }
            }
            Text("İmzalar: seçili dönemde imza isteyen proje/hafta sayısı. Diğer sayaçlar sunucudaki kayıtlar; — doğrulanmadı.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            AdmAction("Çalışma ekle",{onQuickWork(selectedDay)},icon=Icons.Default.Add,enabled=state.projects.any{!it.archived}&&state.workers.any{WorkerPay.kind(it,selectedDay).field})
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
            Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
                AdmAction("Yenile",{refresh++;scope.launch{TeamForegroundSync.refresh(ctx)}},Modifier.weight(1f),Icons.Default.Refresh,primary=false)
                AdmAction("Ekip sayfası",{
                    session?.let{runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(it.url)))}}
                },Modifier.weight(1f),Icons.Default.Language,primary=false,enabled=session!=null)
            }
            AdmSection("Çalışanlar", Icons.Default.Groups)
            val names = (state.workers.map { it.name } + work.map { it.entry.worker }).distinct()
            if (names.isEmpty()) AdmEmpty("Henüz çalışan yok", "Ayarlar → Çalışanlar bölümünden ekleyin.", Icons.Default.Groups)
            else AdmCard(padding = 0.dp) {
                names.forEachIndexed { index, name ->
                    val rows = work.filter { it.entry.worker == name }
                    val rate = costs.lines.singleOrNull{it.name==name}?.rate
                    val pay = costs.lines.singleOrNull{it.name==name}?.amount
                    val hours = r2(rows.sumOf { it.entry.hours() })
                    val projectCount = rows.map { it.entry.project }.distinct().size
                    if (index > 0) AdmDivider()
                    AdmListRow(name, "${hoursText(hours)} sa · $projectCount proje · ${rate?.let { money(it) + " / sa" } ?: "Ücret eksik"}", Icons.Default.PersonOutline,
                        trailing = {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(pay?.let(::money) ?: "—", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp))
                            }
                        }, onClick = { selected = name })
                }
            }
            selected?.let { name ->
                val rows = work.filter { it.entry.worker == name }
                val worker = state.workers.singleOrNull { it.name == name }
                val hours = r2(rows.sumOf { it.entry.hours() })
                AdmSheet(name, { selected = null }, if (monthly) "${reportMonths[month.monthValue - 1]} ${month.year}" else "$year · Hafta $week") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AdmStat("Çalışma", "${hoursText(hours)} sa", Icons.Default.Schedule, Modifier.weight(1f))
                        AdmStat("Saatlik ödeme", costs.lines.singleOrNull{it.name==name}?.amount?.let(::money) ?: "—", Icons.Default.Payments, Modifier.weight(1f))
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
        }
    }

}

@Composable
private fun TeamBandMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .8f), style = MaterialTheme.typography.labelSmall)
        Text(value, color = MaterialTheme.colorScheme.inversePrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
