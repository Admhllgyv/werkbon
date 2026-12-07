package com.admtechnics.werkbon

import android.app.TimePickerDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField
import java.time.temporal.IsoFields

data class WorkEntry(val day: Int, val project: String, val worker: String, val start: Int, val pause: Int, val end: Int, val sourceId: String = "") { fun hours(): Double { val net = end - start - pause; return if (net <= 0) 0.0 else r2(net / 60.0) } }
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
            DataFiles.writeText(ctx, WEEKS_FILE, json.toString())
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
private fun PausePickerContent(minutes: Int, onApply: (Int) -> Unit) {
    var duration by rememberSaveable(minutes) { mutableStateOf(minutes.coerceIn(0, 1439)) }
    val presets = listOf(0 to "Yok", 15 to "15 dk", 30 to "30 dk", 45 to "45 dk", 60 to "1 sa", 90 to "90 dk", 105 to "105 dk", 120 to "2 sa")
    presets.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { (value, text) ->
                FilterChip(selected = duration == value, onClick = { duration = value }, label = { Text(text, style = MaterialTheme.typography.labelMedium) }, modifier = Modifier.weight(1f))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DurationStepper("Saat", duration / 60, 23, { duration = it * 60 + duration % 60 }, Modifier.weight(1f))
        DurationStepper("Dakika", duration % 60, 59, { duration = (duration / 60) * 60 + it }, Modifier.weight(1f))
    }
    AdmAction("Molayı uygula", { onApply(duration) }, icon = Icons.Default.Check)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClockPickerContent(minutes: Int, onApply: (Int) -> Unit) {
    val time = rememberTimePickerState(initialHour = minutes / 60, initialMinute = minutes % 60, is24Hour = true)
    var numericInput by rememberSaveable(minutes) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (numericInput) TimeInput(time) else TimePicker(time)
    }
    TextButton(onClick = { numericInput = !numericInput; focus.clearFocus(); keyboard?.hide() }, modifier = Modifier.fillMaxWidth()) {
        Icon(if (numericInput) Icons.Default.Schedule else Icons.Default.Keyboard, null, Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (numericInput) "Saat kadranına dön" else "Klavyeyle gir")
    }
    AdmAction("Saati uygula", { focus.clearFocus(); keyboard?.hide(); onApply(time.hour * 60 + time.minute) }, icon = Icons.Default.Check)
}

@Composable
private fun DurationStepper(label: String, value: Int, maximum: Int, onChange: (Int) -> Unit, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = { onChange(value + 1) }, enabled = value < maximum) {
                Icon(Icons.Default.KeyboardArrowUp, "$label artır", tint = if (value < maximum) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
            Text(value.toString().padStart(2, '0'), fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { onChange(value - 1) }, enabled = value > 0) {
                Icon(Icons.Default.KeyboardArrowDown, "$label azalt", tint = if (value > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun WorkEntryEditor(
    entry: WorkEntry, projects: List<String>, workers: List<String>, isNew: Boolean,
    onDismiss: () -> Unit, onSave: (WorkEntry) -> Unit, onDelete: () -> Unit
) {
    var draft by rememberSaveable(entry, stateSaver = WorkDraftSaver) { mutableStateOf(entry) }
    var editorPage by rememberSaveable(entry) { mutableStateOf("entry") }
    var confirmDelete by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val valid = draft.project.isNotBlank() && draft.worker.isNotBlank() && draft.end > draft.start + draft.pause
    fun openPage(page: String) { focus.clearFocus(); keyboard?.hide(); editorPage = page }
    val sheetTitle = when (editorPage) {
        "start" -> "Başlangıç"
        "pause" -> "Mola süresi"
        "end" -> "Bitiş"
        else -> if (isNew) "Çalışma ekle" else "Çalışmayı düzenle"
    }
    val sheetSubtitle = when (editorPage) {
        "pause" -> "Süreyi seçin · klavye gerektirmez"
        "start", "end" -> "24 saat biçimi"
        else -> dayTr.getOrElse(entry.day) { "Çalışma" }
    }
    // Only one sheet is mounted. Keeping the draft above this key preserves it while
    // returning from a clock, close/back, or a swipe that hides the current sheet.
    key(editorPage) {
        AdmSheet(sheetTitle, {
            focus.clearFocus(); keyboard?.hide()
            if (editorPage == "entry") onDismiss() else editorPage = "entry"
        }, sheetSubtitle) {
            when (editorPage) {
                "pause" -> PausePickerContent(draft.pause) { draft = draft.copy(pause = it); editorPage = "entry" }
                "start" -> ClockPickerContent(draft.start) { draft = draft.copy(start = it); editorPage = "entry" }
                "end" -> ClockPickerContent(draft.end) { draft = draft.copy(end = it); editorPage = "entry" }
                else -> {
                    Picker("Proje", draft.project, (projects + draft.project).filter { it.isNotBlank() }.distinct(), { draft = draft.copy(project = it) }, Modifier.fillMaxWidth())
                    Picker("Çalışan", draft.worker, (workers + draft.worker).filter { it.isNotBlank() }.distinct(), { worker ->
                        val times = defaultTimes(worker)
                        draft = draft.copy(worker = worker, start = times[0], pause = times[1], end = times[2])
                    }, Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeButton("Başlangıç", draft.start, { openPage("start") }, Modifier.weight(1f))
                        TimeButton("Mola", draft.pause, { openPage("pause") }, Modifier.weight(1f))
                        TimeButton("Bitiş", draft.end, { openPage("end") }, Modifier.weight(1f))
                    }
                    AdmStat("Net çalışma", "${hoursText(draft.hours())} saat", Icons.Default.Schedule)
                    if (!valid) Text("Bitiş, başlangıç ve mola toplamından sonra olmalı.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    AdmAction("Kaydet", { onSave(draft) }, icon = Icons.Default.Check, enabled = valid)
                    if (!isNew) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("Çalışma kaydını sil", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (confirmDelete) AdmConfirm("Çalışma silinsin mi?", "${entry.worker} · ${hoursText(entry.hours())} saat kaydı silinecek.", "Sil", { confirmDelete = false; onDelete() }, { confirmDelete = false }, destructive = true)
}

@Composable
fun EntryCard(e: WorkEntry, projects: List<String>, workers: List<String>, onChange: (WorkEntry) -> Boolean, onDelete: () -> Boolean) {
    var edit by rememberSaveable(e) { mutableStateOf(false) }
    AdmListRow(
        title = e.worker, subtitle = "${e.project}\n${hm(e.start)} – ${hm(e.end)} · Mola ${hm(e.pause)}",
        icon = Icons.Default.PersonOutline,
        trailing = { Column(horizontalAlignment = Alignment.End) {
            Text("${hoursText(e.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Default.Edit, "Düzenle", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } }, onClick = { edit = true }
    )
    if (edit) WorkEntryEditor(e, projects, workers, false, { edit = false }, { if (onChange(it)) edit = false }, { if (onDelete()) edit = false })
}

@Composable
fun WerkbonScreen(state: AppState, title: String) {
    val ctx = LocalContext.current
    val syncScope = rememberCoroutineScope()
    var activePdf by remember { mutableStateOf<File?>(null) }
    var pdfChoice by remember { mutableStateOf<String?>(null) }
    var pdfBusy by remember { mutableStateOf(false) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    val workRevision by WeekStore.changes.collectAsState()
    var weeks by remember { mutableStateOf(WeekStore.load(ctx)) }
    LaunchedEffect(workRevision) { weeks=WeekStore.load(ctx) }
    var newEntry by rememberSaveable(stateSaver = OptionalWorkDraftSaver) { mutableStateOf<WorkEntry?>(null) }
    var expenseRevision by remember { mutableStateOf(0) }
    val weekKey = "$year-W$week"
    val entries = weeks[weekKey].orEmpty()
    val expenses = remember(weekKey, expenseRevision) { ExpenseStore.load(ctx)[weekKey].orEmpty() }
    val projects = orderedProjectLabels(state, state.projects.map { "${it.code} - ${it.name}" })
    val workers = state.workers.map { it.name }
    val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    fun saveEntries(list: List<WorkEntry>): Boolean {
        return try {
            DataFiles.withLock {
                TeamCorrectionSync.requireFinancialStable(ctx)
                val current = LinkedHashMap(WeekStore.load(ctx))
                val previousTeam=entries.filter{it.sourceId.startsWith("team:")}
                check(previousTeam==list.filter{it.sourceId.startsWith("team:")}) {
                    "Ekipten gelen saatleri Ekip > Gelen kayıtlar > Aktarım > Aktarılan kayıtları düzenle bölümünden değiştirin."
                }
                check(current[weekKey].orEmpty()==entries) {
                    weeks=current
                    "Bu haftanın saatleri başka bir işlemde değişti. Güncel listeyi kontrol edip tekrar deneyin."
                }
                current[weekKey] = list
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
            Toast.makeText(ctx, "Çalışma kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show(); false
        }
    }
    LaunchedEffect(year, week) { WeekNav.year = year; WeekNav.week = week }
    AdmScreen {
        AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
        AdmHero("Haftalık toplam", "${hoursText(entries.sumOf { it.hours() })} saat", "${entries.map { it.project }.distinct().size} proje · ${entries.map { it.worker }.distinct().size} çalışan", Icons.Default.CalendarMonth)
        AdmCard(padding = 0.dp) {
            val lastDay = lastVisibleWorkDay(entries, expenses)
            for (day in 0..lastDay) {
                key(weekKey, day) {
                    var expanded by rememberSaveable(weekKey, day) { mutableStateOf(false) }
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
                            rows.forEach { indexed ->
                                EntryCard(indexed.value, orderedProjectLabels(state, projects + indexed.value.project), workers,
                                    { value -> saveEntries(entries.toMutableList().also { it[indexed.index] = value }) },
                                    { saveEntries(entries.toMutableList().also { it.removeAt(indexed.index) }) })
                            }
                            AdmAction("Çalışma ekle", {
                                val worker = workers.first(); val times = defaultTimes(worker)
                                newEntry = WorkEntry(day, projects.first(), worker, times[0], times[1], times[2])
                            }, icon = Icons.Default.Add, enabled = projects.isNotEmpty() && workers.isNotEmpty())
                            if (projects.isEmpty() || workers.isEmpty()) Text("Önce bir proje ve çalışan ekleyin.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            AdmSection("Fiş ve giderler", Icons.Default.ReceiptLong)
                            ExpensesSection(state, weekKey, day) { expenseRevision++ }
                        }
                    }
                    if (day < lastDay) AdmDivider()
                }
            }
        }
        AdmSection("Werkbon PDF", Icons.Default.PictureAsPdf)
        val pdfProjects = orderedProjectLabels(state, (entries.map { it.project } + expenses.map { it.project }).distinct())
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
        WorkEntryEditor(draft, projects, workers, true, { newEntry = null }, { if (saveEntries(entries + it)) newEntry = null }, { newEntry = null })
    }
    fun generatePdf(label: String, includeSignatures: Boolean) {
        if (pdfBusy) return
        val selectedYear = year
        val selectedWeek = week
        val selectedKey = weekKey
        pdfChoice = null
        pdfBusy = true
        syncScope.launch {
            try {
                val (file, signatureSummary) = withContext(Dispatchers.IO) {
                    val (allWeeks,currentState)=DataFiles.withLock { TeamCorrectionSync.requireClear(ctx); WeekStore.load(ctx) to Store.load(ctx) }
                    val snapshot=allWeeks[selectedKey].orEmpty()
                    val bundle=if(includeSignatures) {
                        val session=TeamCredentials.load(ctx)?:error("Önce ekip bağlantısını kurun.")
                        TeamPdfSignatures.load(ctx,currentState,session,label,allWeeks,selectedYear,selectedWeek)
                    } else TeamPdfSignatures.Bundle(emptyList(),0)
                    val signatures=bundle.signatures
                    if(includeSignatures) check(signatures.isNotEmpty()) {
                        "Bu proje ve hafta için telefondaki saatlerle eşleşen geçerli imza bulunamadı. Önce eşitleyin veya yeniden imzalatın; isterseniz imzasız PDF seçin."
                    }
                    val coverage=if(includeSignatures)TeamSignatureCoverage.coverage(snapshot.filter { it.project==label },mondayOf(selectedYear,selectedWeek),signatures) else null
                    PdfMaker.admContextHolder = ctx
                    val record = DataFiles.withLock {
                        TeamCorrectionSync.requireClear(ctx)
                        val latestWeeks=WeekStore.load(ctx)
                        val latest=latestWeeks[selectedKey].orEmpty()
                        check(latest==snapshot&&(!includeSignatures||latestWeeks==allWeeks&&Store.load(ctx)==currentState)) {
                            "Saatler veya proje bilgileri değişti; PDF'yi yeniden oluşturun."
                        }
                        val generated = PdfMaker.makePdf(ctx, currentState, label, latest,
                            ExpenseStore.load(ctx)[selectedKey].orEmpty(), selectedYear, selectedWeek,
                            File(ctx.cacheDir, "werkbon_generation"), signatures,bundle.excluded).file
                        try {
                            DocumentStore.record(ctx, DocumentType.WERKBON,
                                resolveProject(currentState, label)?.code ?: label.substringBefore(" - ").trim(),
                                label, selectedYear, selectedWeek, generated)
                        } finally { generated.delete() }
                    }
                    val summary=coverage?.let {
                        "İmzalı çalışma: ${it.signedMinutes/60} sa ${it.signedMinutes%60} dk / ${it.totalMinutes/60} sa ${it.totalMinutes%60} dk" +
                            (if(bundle.excluded>0) " · ${bundle.excluded} imza doğrulanamadı; eklenmedi." else "") +
                            (if(it.signedMinutes<it.totalMinutes) " · Belge kısmi imzalı." else "")
                    }
                    (DocumentStore.file(ctx, record) ?: error("Oluşturulan PDF arşivde bulunamadı.")) to summary
                }
                activePdf = file
                if(signatureSummary!=null)Toast.makeText(ctx,signatureSummary,Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "PDF oluşturulamadı: ${e.message}", Toast.LENGTH_LONG).show()
                if (includeSignatures) pdfChoice = label
            } finally { pdfBusy = false }
        }
    }
    pdfChoice?.let { label ->
        if (TeamCredentials.load(ctx) == null) {
            LaunchedEffect(label) { generatePdf(label, false) }
        } else {
            AlertDialog(onDismissRequest = { pdfChoice = null },
                title = { Text("Werkbon PDF") },
                text = { Text("İmzaları tarih ve saatleriyle doğrulayıp ekleyebilirsiniz. Eksik kapsam PDF'de açıkça gösterilir. İmzasız belge de oluşturabilirsiniz.") },
                confirmButton = { TextButton(onClick = { generatePdf(label, true) }, enabled = !pdfBusy) { Text("İmzaları ekle") } },
                dismissButton = { TextButton(onClick = { generatePdf(label, false) }, enabled = !pdfBusy) { Text("İmzasız PDF") } })
        }
    }
    activePdf?.let { PdfActionDialog(it) { activePdf = null } }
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
fun savePdfToDownloads(ctx: Context, file: File) {
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val contentValues = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, file.name); put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf"); put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS) }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) { resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { input -> input.copyTo(out) } }; Toast.makeText(ctx, "İndirilenler'e kaydedildi.", Toast.LENGTH_LONG).show() }
        } else {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            file.copyTo(File(downloadsDir, file.name), overwrite = true)
            Toast.makeText(ctx, "İndirilenler'e kaydedildi.", Toast.LENGTH_LONG).show()
        }
    } catch (e: Exception) { Toast.makeText(ctx, "Kaydetme hatası: ${e.message}", Toast.LENGTH_LONG).show() }
}
fun sharePdf(ctx: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        ctx.startActivity(Intent.createChooser(intent, "PDF Paylaş"))
    } catch (e: Exception) { Toast.makeText(ctx, "Hata: ${e.message}", Toast.LENGTH_LONG).show() }
}
