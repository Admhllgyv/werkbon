package com.admtechnics.werkbon

import android.app.TimePickerDialog
import android.app.DatePickerDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField
import java.time.temporal.IsoFields

data class WorkEntry(val day: Int, val project: String, val worker: String, val start: Int, val pause: Int, val end: Int, val sourceId: String = "") {
    fun netMinutes():Int=(end-start-pause).coerceAtLeast(0)
    fun hours():Double=r2(netMinutes()/60.0)
}
object WeekNav { var year: Int = LocalDate.now().get(IsoFields.WEEK_BASED_YEAR); var week: Int = LocalDate.now().get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
object WeekStore {
    private const val WEEKS_FILE = "werkbon_weeks.json"
    private val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val changes: kotlinx.coroutines.flow.StateFlow<Long> = revision
    fun load(ctx: Context): Map<String, List<WorkEntry>> {
        val raw = DataFiles.readText(ctx, WEEKS_FILE) ?: return emptyMap()
        val json = JSONObject(raw)
        val weeks = LinkedHashMap<String, List<WorkEntry>>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next(); val rows = json.getJSONArray(key)
            weeks[key] = (0 until rows.length()).map { index ->
                val item = rows.getJSONObject(index)
                WorkEntry(item.getInt("day"), item.getString("project"), item.getString("worker"), item.getInt("start"), item.getInt("pause"), item.getInt("end"), item.optString("sourceId", ""))
            }
        }
        return weeks
    }
    fun save(ctx: Context, weeks: Map<String, List<WorkEntry>>) {
        val json = JSONObject()
        for ((key, entries) in weeks) {
            val rows = JSONArray()
            for (entry in entries) rows.put(JSONObject().put("day", entry.day).put("project", entry.project).put("worker", entry.worker).put("start", entry.start).put("pause", entry.pause).put("end", entry.end).put("sourceId", entry.sourceId))
            json.put(key, rows)
        }
        DataFiles.withLock {
            val touched=ProjectActivity.changedLabels(load(ctx),weeks){it.project}
            DataFiles.writeText(ctx, WEEKS_FILE, json.toString())
            ProjectActivity.record(ctx,touched)
            revision.value=revision.value+1
        }
    }
}

val dayTr = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")
val dayNl = listOf("Maandag", "Dinsdag", "Woensdag", "Donderdag", "Vrijdag", "Zaterdag", "Zondag")
 
/** Saturday is always selectable; show Sunday only when a Sunday record exists. */
internal fun lastVisibleWorkDay(entries: List<WorkEntry>, expenses: List<Expense>): Int =
    if (entries.any { it.day == 6 } || expenses.any { it.day == 6 }) 6 else 5
fun r2(x: Double): Double = Math.round(x * 100.0) / 100.0
fun hm(m: Int): String = "%02d:%02d".format(m / 60, m % 60)
fun defaultTimes(worker: String): List<Int> = if (worker == "Adem") listOf(330, 105, 1035) else listOf(420, 45, 945)
fun mondayOf(year: Int, week: Int): LocalDate = LocalDate.of(year, 1, 4).with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, week.toLong()).with(ChronoField.DAY_OF_WEEK, 1L)
fun pickTime(ctx: Context, minutes: Int, onPicked: (Int) -> Unit) { TimePickerDialog(ctx, { _, h, m -> onPicked(h * 60 + m) }, minutes / 60, minutes % 60, true).show() }

private fun workDraftJson(entry: WorkEntry): String = JSONObject().put("day", entry.day).put("project", entry.project).put("worker", entry.worker).put("start", entry.start).put("pause", entry.pause).put("end", entry.end).put("sourceId", entry.sourceId).toString()
private fun workDraftFromJson(value: String): WorkEntry? = runCatching {
    val item = JSONObject(value)
    WorkEntry(item.getInt("day"), item.getString("project"), item.getString("worker"), item.getInt("start"), item.getInt("pause"), item.getInt("end"), item.optString("sourceId", ""))
}.getOrNull()
private val WorkDraftSaver = Saver<WorkEntry, String>(save = { workDraftJson(it) }, restore = { workDraftFromJson(it) })
private val OptionalWorkDraftSaver = Saver<WorkEntry?, String>(save = { it?.let(::workDraftJson).orEmpty() }, restore = { workDraftFromJson(it) })

@Composable
private fun TimeButton(label: String, minutes: Int, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick, modifier = modifier.heightIn(min = 60.dp),
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(hm(minutes), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun WorkTimePickerContent(minutes: Int, onApply: (Int) -> Unit) {
    val safeMinutes=minutes.coerceIn(0,1439)
    var hour by rememberSaveable(safeMinutes){mutableIntStateOf(safeMinutes/60)}
    var minute by rememberSaveable(safeMinutes){mutableIntStateOf(safeMinutes%60)}
    var selectingHour by rememberSaveable(safeMinutes){mutableStateOf(true)}
    var afternoon by rememberSaveable(safeMinutes){mutableStateOf(safeMinutes/60>=12)}
    Column(Modifier.fillMaxWidth().testTag("work-clock"),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(selected=selectingHour,onClick={selectingHour=true;afternoon=hour>=12},
                label={Text("%02d".format(hour),fontSize=28.sp)},modifier=Modifier.semantics{contentDescription="Saat seçin"})
            Text(":",fontSize=26.sp)
            FilterChip(selected=!selectingHour,onClick={selectingHour=false},
                label={Text("%02d".format(minute),fontSize=28.sp)},modifier=Modifier.semantics{contentDescription="Dakikayı seçin"})
        }
        if(selectingHour) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(selected=!afternoon,onClick={afternoon=false},label={Text("00–11")})
            FilterChip(selected=afternoon,onClick={afternoon=true},label={Text("12–23")})
        }else Text("Dakika seçin · gerekirse + / − ile düzeltin",style=MaterialTheme.typography.bodySmall)
        BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            val diameter=minOf(maxWidth,264.dp)
            val target=minOf(44.dp,diameter*0.17f)
            val radius=(diameter-target)/2
            Surface(shape=CircleShape,color=MaterialTheme.colorScheme.surfaceVariant,modifier=Modifier.size(diameter)){
                Box {
                    Box(Modifier.align(Alignment.Center).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    repeat(12){index->
                        val value=if(selectingHour)(index+if(afternoon)12 else 0) else index*5
                        val chosen=if(selectingHour)value==hour else value==minute
                        val angle=(index*30-90)*Math.PI/180
                        val x=(diameter-target)/2+radius*kotlin.math.cos(angle).toFloat()
                        val y=(diameter-target)/2+radius*kotlin.math.sin(angle).toFloat()
                        Surface(onClick={
                            if(selectingHour){hour=value;selectingHour=false}
                            else minute=value
                        },modifier=Modifier.offset(x=x,y=y).size(target).semantics{
                            contentDescription=if(selectingHour)"$value saat" else "$value dakika"
                        },shape=CircleShape,color=if(chosen)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor=if(chosen)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant){
                            Box(contentAlignment=Alignment.Center){Text("%02d".format(value),fontWeight=if(chosen)FontWeight.Bold else FontWeight.Normal)}
                        }
                    }
                }
            }
        }
        if(!selectingHour)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            OutlinedButton(onClick={minute=(minute+59)%60},modifier=Modifier.semantics{contentDescription="Bir dakika azalt"}){Text("−1")}
            Text("%02d".format(minute)+" dk",style=MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick={minute=(minute+1)%60},modifier=Modifier.semantics{contentDescription="Bir dakika artır"}){Text("+1")}
        }
        AdmAction("Tamam",{onApply(hour*60+minute)},icon=Icons.Default.Check)
    }
}

@Composable
internal fun WorkEntryEditor(
    entry: WorkEntry, projects: List<String>, workers: List<String>, isNew: Boolean,
    onDismiss: () -> Unit, onSave: (WorkEntry) -> Unit, onDelete: () -> Unit,
    defaults:(String)->List<Int> = ::defaultTimes,
    busy:Boolean = false,
    error:String = "",
    selectedDate:LocalDate?=null,
    onDateChange:((LocalDate)->Unit)?=null,
    preserveTimeOnWorkerChange:Boolean=false,
    sourceInfo:String="",
    saveLabel:String="Kaydet",
    deleteConfirmText:String?=null
) {
    val context=LocalContext.current
    var draft by rememberSaveable(entry, stateSaver = WorkDraftSaver) { mutableStateOf(entry) }
    var editorPage by rememberSaveable(entry) { mutableStateOf("entry") }
    var confirmDelete by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val valid = draft.project.isNotBlank() && draft.worker.isNotBlank() && draft.end > draft.start + draft.pause
    fun openPage(page: String) { focus.clearFocus(); keyboard?.hide(); editorPage = page }
    val sheetTitle = when (editorPage) {
        "start" -> "Başlangıç"
        "pause" -> "Mola"
        "end" -> "Bitiş"
        else -> if (isNew) "Çalışma ekle" else "Çalışmayı düzenle"
    }
    val sheetSubtitle = when (editorPage) {
        "start", "pause", "end" -> "Saat ve dakika seç"
        else -> selectedDate?.toString()?:dayTr.getOrElse(entry.day) { "Çalışma" }
    }
    // Only one sheet is mounted. Keeping the draft above this key preserves it while
    // returning from a clock, close/back, or a swipe that hides the current sheet.
    key(editorPage) {
        AdmSheet(sheetTitle, {
            focus.clearFocus(); keyboard?.hide()
            if (!busy) { if (editorPage == "entry") onDismiss() else editorPage = "entry" }
        }, sheetSubtitle) {
            when (editorPage) {
                "pause" -> WorkTimePickerContent(draft.pause) { draft = draft.copy(pause = it); editorPage = "entry" }
                "start" -> WorkTimePickerContent(draft.start) { draft = draft.copy(start = it); editorPage = "entry" }
                "end" -> WorkTimePickerContent(draft.end) { draft = draft.copy(end = it); editorPage = "entry" }
                else -> {
                    if(sourceInfo.isNotBlank())Text(sourceInfo,style=MaterialTheme.typography.bodySmall)
                    if(selectedDate!=null&&onDateChange!=null)AdmAction(selectedDate.toString(),{
                        DatePickerDialog(context,{_,y,m,d->onDateChange(LocalDate.of(y,m+1,d))},selectedDate.year,selectedDate.monthValue-1,selectedDate.dayOfMonth).show()
                    },icon=Icons.Default.CalendarToday,primary=false,enabled=!busy)
                    Picker("Proje", draft.project, (projects + draft.project).filter { it.isNotBlank() }.distinct(), { if(!busy) draft = draft.copy(project = it) }, Modifier.fillMaxWidth().testTag("work-project-picker"))
                    if(entry.sourceId.startsWith("team:")) AdmListRow("Çalışan",entry.worker,Icons.Default.PersonOutline)
                    else Picker("Çalışan", draft.worker, (workers + draft.worker).filter { it.isNotBlank() }.distinct(), { worker ->
                        val times = defaults(worker)
                        if(!busy) draft = if(preserveTimeOnWorkerChange)draft.copy(worker=worker) else draft.copy(worker = worker, start = times[0], pause = times[1], end = times[2])
                    }, Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeButton("Başlangıç", draft.start, { if(!busy) openPage("start") }, Modifier.weight(1f))
                        TimeButton("Mola", draft.pause, { if(!busy) openPage("pause") }, Modifier.weight(1f))
                        TimeButton("Bitiş", draft.end, { if(!busy) openPage("end") }, Modifier.weight(1f))
                    }
                    AdmStat("Net çalışma", "${hoursText(draft.hours())} saat", Icons.Default.Schedule)
                    if (!valid) Text("Bitiş, başlangıç ve mola toplamından sonra olmalı.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
                    AdmAction(saveLabel, { onSave(draft) }, icon = Icons.Default.Check, enabled = valid&&!busy)
                    if (!isNew) TextButton(onClick = { confirmDelete = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("Çalışma kaydını sil", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (confirmDelete) AdmConfirm("Çalışma silinsin mi?", deleteConfirmText?:if(entry.sourceId.startsWith("team:"))
        "${entry.worker} · Bu çalışma portalda da iptal edilecek. Geçmiş ve bağlı fişler korunur."
        else "${entry.worker} · ${hoursText(entry.hours())} saat kaydı silinecek.",
        "Sil", { confirmDelete = false; onDelete() }, { confirmDelete = false }, destructive = true)
}

@Composable
private fun EntryCard(e: WorkEntry,onEdit:()->Unit) {
    AdmListRow(
        title = e.worker, subtitle = "${e.project}\n${hm(e.start)} – ${hm(e.end)} · Mola ${hm(e.pause)}",
        icon = Icons.Default.PersonOutline,
        trailing = { Column(horizontalAlignment = Alignment.End) {
            Text("${hoursText(e.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Default.Edit, "Düzenle", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } }, onClick = onEdit
    )
}

@Composable
internal fun WerkbonScreen(state: AppState, title: String, initialAction:String="",initialDay:Int=0,
    correctImported:suspend (Context,TeamCorrectionSync.Located,WorkEntry?)->Unit=TeamCorrectionSync::changeFromWerkbon,
    historicalWork:ReportWork?=null,onHistoricalWorkOpened:()->Unit={},
    onManualProforma:((String,Int,Int)->Unit)?=null) {
    val ctx = LocalContext.current
    val syncScope = rememberCoroutineScope()
    var activePdf by remember { mutableStateOf<File?>(null) }
    var pdfPeriod by remember { mutableStateOf<Triple<String,Int,Int>?>(null) }
    var pdfChoice by remember { mutableStateOf<String?>(null) }
    var pdfBusy by remember { mutableStateOf(false) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    val workRevision by WeekStore.changes.collectAsState()
    var weeks by remember { mutableStateOf(WeekStore.load(ctx)) }
    LaunchedEffect(workRevision) { weeks=WeekStore.load(ctx) }
    var newEntry by rememberSaveable(stateSaver = OptionalWorkDraftSaver) { mutableStateOf<WorkEntry?>(null) }
    var editing by rememberSaveable(stateSaver = OptionalWorkDraftSaver) { mutableStateOf<WorkEntry?>(null) }
    var workBusy by remember { mutableStateOf(false) }
    var workError by remember { mutableStateOf("") }
    LaunchedEffect(historicalWork){
        val row=historicalWork?:return@LaunchedEffect
        val current=WeekStore.load(ctx)
        year=row.year;week=row.week;weeks=current
        if(current["${row.year}-W${row.week}"].orEmpty().count{it==row.entry}==1)editing=row.entry
        else Toast.makeText(ctx,"Çalışma değişmiş. Güncel kaydı açın.",Toast.LENGTH_LONG).show()
        onHistoricalWorkOpened()
    }
    val correctionRevision by TeamCorrectionSync.changes.collectAsState()
    var recoveryPending by remember { mutableStateOf(runCatching{TeamCorrectionSync.pending(ctx)}.getOrDefault(false)) }
    LaunchedEffect(correctionRevision,workRevision){
        recoveryPending=runCatching{TeamCorrectionSync.pending(ctx)}.getOrDefault(false)
    }
    val localCorrectionSaved=remember(correctionRevision,workRevision,recoveryPending){
        runCatching{TeamCorrectionSync.pendingLocalSaved(ctx)}.getOrDefault(false)
    }
    var discardCorrection by remember { mutableStateOf(false) }
    var showSunday by rememberSaveable(year, week) { mutableStateOf(false) }
    var expenseRevision by remember { mutableStateOf(0) }
    val expenseLedgerRevision by ExpenseStore.changes.collectAsState()
    val receiptCorrectionRevision by TeamReceiptCorrection.changes.collectAsState()
    val receiptPending=remember(receiptCorrectionRevision){TeamReceiptCorrection.pending(ctx)}
    var receiptRecoveryBusy by remember{mutableStateOf(false)}
    var receiptRecoveryError by remember{mutableStateOf("")}
    var discardReceipt by remember{mutableStateOf(false)}
    val weekKey = "$year-W$week"
    val entries = weeks[weekKey].orEmpty()
    val expenses = remember(weekKey, expenseRevision, expenseLedgerRevision) { ExpenseStore.load(ctx)[weekKey].orEmpty() }
    val projects = rememberActiveProjectLabels(state)
    fun workersOn(day:Int)=state.workers.filter{it.isField(mondayOf(year,week).plusDays(day.toLong()))}.map{it.name}
    val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    fun dayOf(row:WorkEntry)=mondayOf(year,week).plusDays(row.day.toLong())
    fun saveEntries(previous:WorkEntry?,replacement:WorkEntry?): Boolean {
        return try {
            DataFiles.withLock {
                TeamCorrectionSync.requireManualWorkAllowed(ctx,replacement?.let{TeamCorrectionSync.Located(dayOf(it),it)})
                val current = LinkedHashMap(WeekStore.load(ctx))
                val latest=current[weekKey].orEmpty().toMutableList()
                val index=if(previous==null)-1 else latest.indexOf(previous)
                check(previous==null||latest.count{it==previous}==1){"Bu çalışma değişti veya aynı kayıttan birden fazla var. Güncel listeyi kontrol edin."}
                if(replacement!=null){
                    check(replacement.worker in workersOn(replacement.day)||replacement.worker==previous?.worker){"Etkin bir saha çalışanı seçin."}
                    check(replacement.project in projects||replacement.project==previous?.project){"Etkin bir proje seçin."}
                    check(latest.withIndex().none{(i,row)->i!=index&&row.day==replacement.day&&row.worker==replacement.worker&&
                        row.start<replacement.end&&replacement.start<row.end}){"Bu saatler çalışanın başka bir kaydıyla çakışıyor."}
                }
                val currentState=Store.load(ctx)
                for(row in listOfNotNull(previous,replacement)) TeamCorrectionSync.checkLedgerInvoice(ctx,currentState,row.project,dayOf(row))
                if(index>=0) latest.removeAt(index)
                if(replacement!=null)latest.add(if(index>=0)index else latest.size,replacement)
                current[weekKey] = latest
                WeekStore.save(ctx, current); weeks = current
            }
            // Keep the portal synchronized after every successful Werkbon edit.
            // Network errors must not roll back locally saved hours.
            syncScope.launch(Dispatchers.IO) {
                runCatching { TeamCatalogSync.synchronize(ctx, state) }
                    .onFailure { android.util.Log.w("ADM-TeamSync", "Work record sync deferred") }
            }
            true
        } catch (e: Exception) {
            workError=e.message?:"Çalışma kaydedilemedi."; false
        }
    }
    fun runWorkOperation(operation:suspend ()->Unit){
        if(workBusy)return
        workError="";workBusy=true
        syncScope.launch {
            try{
                operation()
                editing=null
                val pending=TeamCorrectionSync.pending(ctx)
                Toast.makeText(ctx,if(pending)"Telefona kaydedildi · eski portal işlemi ayrı." else "APK kaydı güncel · portal ayrı eşitlenir.",
                    Toast.LENGTH_LONG).show()
            }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
            catch(problem:Exception){workError=problem.message?:"Düzeltme tamamlanamadı."}
            finally{
                workBusy=false
                recoveryPending=runCatching{TeamCorrectionSync.pending(ctx)}.getOrDefault(false)
                weeks=WeekStore.load(ctx)
            }
        }
    }
    fun changeWork(previous:WorkEntry,replacement:WorkEntry?){
        workError=""
        if(previous.sourceId.startsWith("team:")){
            if(replacement==previous){editing=null;return}
            val before=TeamCorrectionSync.Located(dayOf(previous),previous)
            runWorkOperation{
                correctImported(ctx,before,replacement)
                syncScope.launch(Dispatchers.IO){runCatching{TeamCatalogSync.synchronize(ctx,Store.load(ctx))}}
            }
        }else if(saveEntries(previous,replacement))editing=null
    }
    LaunchedEffect(year, week) { WeekNav.year = year; WeekNav.week = week }
    var quickConsumed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialAction){
        val workers=workersOn(initialDay.coerceIn(0,6))
        if(initialAction=="work"&&!quickConsumed&&projects.isNotEmpty()&&workers.isNotEmpty()){
            quickConsumed=true;val worker=workers.first();val times=state.workDefaults(worker)
            newEntry=WorkEntry(initialDay.coerceIn(0,6),projects.first(),worker,times[0],times[1],times[2])
        }
    }
    AdmScreen {
        AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
        AdmHero("Haftalık toplam", "${hoursText(entries.sumOf { it.hours() })} saat", "${entries.map { it.project }.distinct().size} proje · ${entries.map { it.worker }.distinct().size} çalışan", Icons.Default.CalendarMonth)
        val workerHours = remember(entries) {
            entries.groupBy { it.worker }.mapValues { (_, rows) -> rows.sumOf { it.hours() } }
        }
        if (workerHours.isNotEmpty()) AdmSummaryBand(expandToContent = true, semanticsTag = "werkbon-worker-hours") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(13.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(Icons.Default.Groups, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.inversePrimary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Çalışanların haftalık saatleri", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .8f))
                    workerHours.forEach { (worker, hours) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(worker, Modifier.weight(1f), color = MaterialTheme.colorScheme.inverseOnSurface)
                            Text("${hoursText(hours)} sa", color = MaterialTheme.colorScheme.inverseOnSurface,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        if(receiptPending){
            val receiptSaved=remember(receiptCorrectionRevision,expenseLedgerRevision){!TeamReceiptCorrection.hasUnappliedChange(ctx)}
            FinanceNotice(if(receiptSaved)"Fiş telefona kaydedildi. Portal eşitlemesi bekliyor." else "Fiş düzeltmesi bekliyor.")
            val restoredReceipt=TeamRestoreGate.paused(ctx)
            if(restoredReceipt)FinanceNotice("Yedek geri yüklendi. Yalnız sunucuda kesinleşmiş ve telefondaki sonucu aynı olan işlem doğrulanabilir; otomatik eşitleme kapalı kalır.")
            AdmAction(if(restoredReceipt)"Yedekteki fiş sonucunu doğrula" else if(receiptSaved)"Portal eşitlemesini tekrar dene" else "Yarım kalan fiş düzeltmesini tamamla",{
                receiptRecoveryBusy=true;receiptRecoveryError=""
                syncScope.launch{
                    try{
                        val session=TeamCredentials.load(ctx)?:error("Kayıtlı Ekip portalına bağlanın.")
                        val done=if(restoredReceipt)TeamReceiptCorrection.verifyRestored(ctx,session) else TeamReceiptCorrection.resume(ctx,session)
                        if(done)Toast.makeText(ctx,if(restoredReceipt)"Fiş sonucu doğrulandı. Genel eşitleme duraklatılmıştır." else "Fiş düzeltmesi tamamlandı.",Toast.LENGTH_SHORT).show()
                    }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                    catch(e:Exception){receiptRecoveryError=e.message.orEmpty()}
                    finally{receiptRecoveryBusy=false}
                }
            },icon=Icons.Default.Sync,enabled=!receiptRecoveryBusy)
            if(!restoredReceipt&&TeamReceiptCorrection.canAbandon(ctx))AdmAction("Bekleyen fiş düzeltmesini iptal et",{discardReceipt=true},primary=false,enabled=!receiptRecoveryBusy)
        }
        if(discardReceipt)AdmConfirm("Bekleyen fiş düzeltmesi iptal edilsin mi?","Mevcut fiş ve fotoğrafı korunacak.","İptal et",onDismiss={discardReceipt=false},onConfirm={
            discardReceipt=false
            receiptRecoveryBusy=true;receiptRecoveryError=""
            syncScope.launch{
                try{
                    TeamReceiptCorrection.abandonFromWerkbon(ctx)
                    Toast.makeText(ctx,"Bekleyen değişiklik iptal edildi. Mevcut fiş korundu.",Toast.LENGTH_SHORT).show()
                }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                catch(e:Exception){receiptRecoveryError=e.message.orEmpty()}
                finally{receiptRecoveryBusy=false}
            }
        })
        if(receiptRecoveryError.isNotBlank())Text(receiptRecoveryError,color=MaterialTheme.colorScheme.error)
        if(recoveryPending) {
            FinanceNotice(TeamCorrectionSync.pendingMessage(ctx))
            AdmAction(if(localCorrectionSaved)"Portal eşitlemesini tekrar dene" else "Yarım kalan düzeltmeyi tamamla", {
            runWorkOperation{
                check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
                val session=TeamCredentials.load(ctx)?:error("Kayıtlı Ekip portalına bağlanın.")
                TeamCorrectionSync.resume(ctx,session)
            }
        },icon=Icons.Default.Sync,enabled=!workBusy)
            if(runCatching { TeamCorrectionSync.canDiscardQueued(ctx) }.getOrDefault(false))
                AdmAction(if(localCorrectionSaved)"Yerel değişikliği geri al" else "Bekleyen düzeltmeyi iptal et",{discardCorrection=true},primary=false,enabled=!workBusy)
        }
        if(discardCorrection)AdmConfirm("Bekleyen düzeltmeyi iptal et",if(localCorrectionSaved)"Eski saatler telefona geri yüklenecek. Portala yeni işlem gönderilmeyecek." else "Mevcut çalışma kaydı korunacak.","İptal et",
            onDismiss={discardCorrection=false},onConfirm={
                runCatching { TeamCorrectionSync.discardQueued(ctx) }
                    .onSuccess { recoveryPending=false;weeks=WeekStore.load(ctx);workError="" }
                    .onFailure { workError=it.message.orEmpty() }
                discardCorrection=false
            })
        if(workError.isNotBlank()&&editing==null&&newEntry==null)Text(workError,color=MaterialTheme.colorScheme.error)
        val lastDay = maxOf(lastVisibleWorkDay(entries, expenses),if(initialAction in listOf("work","receipt"))initialDay.coerceIn(0,6) else 0,if(showSunday)6 else 0)
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            for (day in 0..lastDay) {
                key(weekKey, day) {
                    AdmCard(Modifier.testTag("work-day-"+day),padding=0.dp){
                    var expanded by rememberSaveable(weekKey, day) { mutableStateOf(initialAction=="work"&&day==initialDay) }
                    var receiptsExpanded by rememberSaveable(weekKey,day){mutableStateOf(false)}
                    val rows = entries.withIndex().filter { it.value.day == day }
                    val dailyTotal = rows.sumOf { it.value.hours() }
                    AdmListRow(dayTr[day], mondayOf(year, week).plusDays(day.toLong()).format(dateFmt), Icons.Default.CalendarToday,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${hoursText(dailyTotal)} sa", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                                Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, if (expanded) "Kapat" else "Aç", Modifier.size(20.dp))
                            }
                        }, onClick = { expanded = !expanded })
                    AnimatedVisibility(expanded) {
                        Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AdmDivider()
                            if (rows.isEmpty()) Text("Henüz çalışma kaydı yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val workers=workersOn(day)
                            rows.forEach { indexed ->
                                EntryCard(indexed.value){workError="";editing=indexed.value}
                            }
                            AdmAction("Çalışma ekle", {
                                val worker = workers.first(); val times = state.workDefaults(worker)
                                workError="";newEntry = WorkEntry(day, projects.first(), worker, times[0], times[1], times[2])
                            }, icon = Icons.Default.Add, enabled = projects.isNotEmpty() && workers.isNotEmpty())
                            if (projects.isEmpty() || workers.isEmpty()) Text("Önce bir proje ve çalışan ekleyin.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val receiptCount=expenses.count{it.day==day}
                            AdmAction("Günün fişleri · $receiptCount",{receiptsExpanded=!receiptsExpanded},
                                icon=if(receiptsExpanded)Icons.Default.KeyboardArrowUp else Icons.Default.ReceiptLong,primary=false)
                            if(receiptsExpanded)ExpensesSection(state,weekKey,day){expenseRevision++}
                        }
                    }
                    }
                }
            }
        }
        if(lastDay<6) AdmAction("Pazar gününü göster",{showSunday=true},icon=Icons.Default.CalendarToday,primary=false)
        AdmSection("Haftanın fiş ve giderleri",Icons.Default.ReceiptLong)
        AdmCard{
            ExpensesSection(state,weekKey,initialDay.coerceIn(0,6),weekly=true,
                openNew=initialAction=="receipt"&&!quickConsumed,onQuickOpened={quickConsumed=true}){expenseRevision++}
        }
        AdmSection("Werkbon PDF", Icons.Default.PictureAsPdf)
        val pdfProjects = orderedProjectLabels(state, (entries.map { it.project } + expenses.map { it.project }).map{WeeklyFinance.projectLabel(state,it)}.distinct())
        if (pdfProjects.isEmpty()) AdmEmpty("Bu hafta henüz boş", "Çalışma veya gider eklediğinde proje PDF’leri burada görünecek.", Icons.Default.Description)
        else AdmCard(padding = 0.dp) {
            pdfProjects.forEachIndexed { index, label ->
                AdmListRow(label, "Werkbon · $year / Hafta $week", Icons.Default.PictureAsPdf,
                    trailing = { IconButton(enabled = !pdfBusy, onClick = { pdfChoice = label }) { Icon(Icons.Default.MoreVert, "PDF işlemleri", tint = MaterialTheme.colorScheme.primary) } },
                    onClick = { if (!pdfBusy) pdfChoice = label })
                if (index < pdfProjects.lastIndex) AdmDivider()
            }
        }
    }
    newEntry?.let { draft ->
        WorkEntryEditor(draft, projects, workersOn(draft.day), true, { newEntry = null }, { if(saveEntries(null,it)) newEntry = null },
            { newEntry = null },state::workDefaults,error=workError)
    }
    editing?.let{row->
        WorkEntryEditor(row,projects,workersOn(row.day),false,{ editing=null },{changeWork(row,it)},{changeWork(row,null)},state::workDefaults,
            busy=workBusy,error=workError)
    }
    fun generatePdf(label: String) {
        if (pdfBusy) return
        val selectedYear = year
        val selectedWeek = week
        pdfChoice = null
        pdfBusy = true
        syncScope.launch {
            try {
                val (file, signatureSummary) = withContext(Dispatchers.IO) {
                    WerkbonDocumentGeneration.create(ctx,label,selectedYear,selectedWeek)
                }
                pdfPeriod=Triple(label,selectedYear,selectedWeek)
                activePdf = file
                if(signatureSummary!=null)Toast.makeText(ctx,signatureSummary,Toast.LENGTH_LONG).show()
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                Toast.makeText(ctx, "PDF oluşturulamadı: ${e.message}", Toast.LENGTH_LONG).show()
            } finally { pdfBusy = false }
        }
    }
    pdfChoice?.let { label ->
        LaunchedEffect(label) { generatePdf(label) }
    }
    activePdf?.let { file ->
        val period=pdfPeriod
        val create=if(onManualProforma!=null&&period!=null) {
            {onManualProforma(period.first,period.second,period.third)}
        } else null
        PdfActionDialog(file,onCreateProforma=create) { activePdf = null;pdfPeriod=null }
    }
}

fun showPdfOptions(ctx: Context, file: File) {
    val options = arrayOf("👁️ Görüntüle", "İndir (Kaydet)", "Paylaş")
    android.app.AlertDialog.Builder(ctx).setTitle("PDF İşlemleri").setItems(options) { _, which ->
        when (which) { 0 -> viewPdf(ctx, file); 1 -> savePdfToDownloads(ctx, file); 2 -> sharePdf(ctx, file) }
    }.show()
}
fun viewPdf(ctx: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, "application/pdf"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY) }
        ctx.startActivity(intent)
    } catch (e: Exception) { Toast.makeText(ctx, "PDF açıcı bulunamadı.", Toast.LENGTH_SHORT).show() }
}
fun savePdfToDownloads(ctx: Context, file: File, preferredName: String? = null) {
    val context=ctx.applicationContext
    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
        try {
            withContext(Dispatchers.IO){
                val name = pdfExportName(context, file, preferredName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver=context.contentResolver
                    val values=ContentValues().apply{
                        put(MediaStore.MediaColumns.DISPLAY_NAME,name)
                        put(MediaStore.MediaColumns.MIME_TYPE,"application/pdf")
                        put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.MediaColumns.IS_PENDING,1)
                    }
                    val uri=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
                    try{
                        checkNotNull(resolver.openOutputStream(uri)).use{out->file.inputStream().use{it.copyTo(out)}}
                        resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
                    }catch(e:Exception){
                        runCatching{resolver.delete(uri,null,null)}
                        throw e
                    }
                } else {
                    val downloads=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    var destination = File(downloads, name)
                    var copyNumber = 1
                    while (!destination.createNewFile()) {
                        destination = File(downloads, "${name.removeSuffix(".pdf")} (${copyNumber++}).pdf")
                    }
                    try {
                        destination.outputStream().use { out -> file.inputStream().use { it.copyTo(out) } }
                    } catch (e: Exception) {
                        destination.delete()
                        throw e
                    }
                }
            }
            Toast.makeText(context,"İndirilenler'e kaydedildi.",Toast.LENGTH_LONG).show()
        }catch(e:Exception){Toast.makeText(context,"PDF kaydedilemedi.",Toast.LENGTH_LONG).show()}
    }
}

fun sharePdf(ctx: Context, file: File, preferredName: String? = null) {
    val context = ctx.applicationContext
    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
        try {
            val attachment = withContext(Dispatchers.IO) {
                val name = pdfExportName(context, file, preferredName)
                createNamedPdfShareCopy(context, file, name)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.pdfshares", attachment)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri(attachment.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(intent, "PDF Paylaş"))
        } catch (_: Exception) {
            Toast.makeText(context, "PDF paylaşılamadı.", Toast.LENGTH_SHORT).show()
        }
    }
}
