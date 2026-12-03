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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField
import java.time.temporal.IsoFields

data class WorkEntry(val day: Int, val project: String, val worker: String, val start: Int, val pause: Int, val end: Int) { fun hours(): Double { val net = end - start - pause; return if (net <= 0) 0.0 else r2(net / 60.0) } }
object WeekNav { var year: Int = LocalDate.now().get(IsoFields.WEEK_BASED_YEAR); var week: Int = LocalDate.now().get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
object WeekStore {
    private const val WEEKS_FILE = "werkbon_weeks.json"
    fun load(ctx: Context): Map<String, List<WorkEntry>> {
        val f = File(ctx.filesDir, WEEKS_FILE); if (!f.exists()) return emptyMap()
        return try { val o = JSONObject(f.readText()); val out = LinkedHashMap<String, List<WorkEntry>>(); val keys = o.keys()
            while (keys.hasNext()) { val k = keys.next(); val arr = o.getJSONArray(k); val list = ArrayList<WorkEntry>()
                for (i in 0 until arr.length()) { val x = arr.getJSONObject(i); list.add(WorkEntry(x.getInt("day"), x.getString("project"), x.getString("worker"), x.getInt("start"), x.getInt("pause"), x.getInt("end"))) }
                out[k] = list }; out } catch (e: Exception) { emptyMap() }
    }
    fun save(ctx: Context, weeks: Map<String, List<WorkEntry>>) {
        val o = JSONObject(); for ((k, list) in weeks) { val arr = JSONArray()
            for (e in list) { arr.put(JSONObject().put("day", e.day).put("project", e.project).put("worker", e.worker).put("start", e.start).put("pause", e.pause).put("end", e.end)) }
            o.put(k, arr) }
        File(ctx.filesDir, WEEKS_FILE).writeText(o.toString())
    }
}
val dayTr = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma")
val dayNl = listOf("Maandag", "Dinsdag", "Woensdag", "Donderdag", "Vrijdag")
fun r2(x: Double): Double = Math.round(x * 100.0) / 100.0
fun hm(m: Int): String = "%02d:%02d".format(m / 60, m % 60)
fun defaultTimes(worker: String): List<Int> = if (worker == "Adem") listOf(330, 105, 1035) else listOf(420, 45, 945)
fun mondayOf(year: Int, week: Int): LocalDate = LocalDate.of(year, 1, 4).with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, week.toLong()).with(ChronoField.DAY_OF_WEEK, 1L)
fun pickTime(ctx: Context, minutes: Int, onPicked: (Int) -> Unit) { TimePickerDialog(ctx, { _, h, m -> onPicked(h * 60 + m) }, minutes / 60, minutes % 60, true).show() }

private fun workDraftJson(entry: WorkEntry): String = JSONObject().put("day", entry.day).put("project", entry.project).put("worker", entry.worker).put("start", entry.start).put("pause", entry.pause).put("end", entry.end).toString()
private fun workDraftFromJson(value: String): WorkEntry? = runCatching {
    val item = JSONObject(value)
    WorkEntry(item.getInt("day"), item.getString("project"), item.getString("worker"), item.getInt("start"), item.getInt("pause"), item.getInt("end"))
}.getOrNull()
private val WorkDraftSaver = Saver<WorkEntry, String>(save = { workDraftJson(it) }, restore = { workDraftFromJson(it) })
private val OptionalWorkDraftSaver = Saver<WorkEntry?, String>(save = { it?.let(::workDraftJson).orEmpty() }, restore = { workDraftFromJson(it) })

@Composable
fun TimeButton(label: String, minutes: Int, onPicked: (Int) -> Unit, modifier: Modifier) {
    var open by rememberSaveable(label, minutes) { mutableStateOf(false) }
    Surface(
        onClick = { open = true }, modifier = modifier.heightIn(min = 60.dp),
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(hm(minutes), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
    if (open) {
        var hour by rememberSaveable(minutes) { mutableStateOf((minutes / 60).toString().padStart(2, '0')) }
        var minute by rememberSaveable(minutes) { mutableStateOf((minutes % 60).toString().padStart(2, '0')) }
        val valid = hour.toIntOrNull()?.let { it in 0..23 } == true && minute.toIntOrNull()?.let { it in 0..59 } == true
        AdmSheet(label, onDismiss = { open = false }, subtitle = if (label == "Mola") "Mola süresi · saat ve dakika" else "24 saat biçimi") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AdmField("Saat", hour, { if (it.length <= 2 && it.all(Char::isDigit)) hour = it }, Modifier.weight(1f), keyboardType = KeyboardType.Number)
                AdmField("Dakika", minute, { if (it.length <= 2 && it.all(Char::isDigit)) minute = it }, Modifier.weight(1f), keyboardType = KeyboardType.Number)
            }
            AdmAction("Saati uygula", { onPicked(hour.toInt() * 60 + minute.toInt()); open = false }, icon = Icons.Default.Check, enabled = valid)
        }
    }
}

@Composable
private fun WorkEntryEditor(
    entry: WorkEntry, projects: List<String>, workers: List<String>, isNew: Boolean,
    onDismiss: () -> Unit, onSave: (WorkEntry) -> Unit, onDelete: () -> Unit
) {
    var draft by rememberSaveable(entry, stateSaver = WorkDraftSaver) { mutableStateOf(entry) }
    var confirmDelete by remember { mutableStateOf(false) }
    val valid = draft.project.isNotBlank() && draft.worker.isNotBlank() && draft.end > draft.start + draft.pause
    AdmSheet(if (isNew) "Çalışma ekle" else "Çalışmayı düzenle", onDismiss, dayTr.getOrElse(entry.day) { "Çalışma" }) {
        Picker("Proje", draft.project, (projects + draft.project).filter { it.isNotBlank() }.distinct(), { draft = draft.copy(project = it) }, Modifier.fillMaxWidth())
        Picker("Çalışan", draft.worker, (workers + draft.worker).filter { it.isNotBlank() }.distinct(), { worker ->
            val times = defaultTimes(worker)
            draft = draft.copy(worker = worker, start = times[0], pause = times[1], end = times[2])
        }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeButton("Başlangıç", draft.start, { draft = draft.copy(start = it) }, Modifier.weight(1f))
            TimeButton("Mola", draft.pause, { draft = draft.copy(pause = it) }, Modifier.weight(1f))
            TimeButton("Bitiş", draft.end, { draft = draft.copy(end = it) }, Modifier.weight(1f))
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
    if (confirmDelete) AdmConfirm("Çalışma silinsin mi?", "${entry.worker} · ${hoursText(entry.hours())} saat kaydı silinecek.", "Sil", { confirmDelete = false; onDelete() }, { confirmDelete = false }, destructive = true)
}

@Composable
fun EntryCard(e: WorkEntry, projects: List<String>, workers: List<String>, onChange: (WorkEntry) -> Unit, onDelete: () -> Unit) {
    var edit by rememberSaveable(e) { mutableStateOf(false) }
    AdmListRow(
        title = e.worker, subtitle = "${e.project}\n${hm(e.start)} – ${hm(e.end)} · Mola ${hm(e.pause)}",
        icon = Icons.Default.PersonOutline,
        trailing = { Column(horizontalAlignment = Alignment.End) {
            Text("${hoursText(e.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Default.Edit, "Düzenle", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } }, onClick = { edit = true }
    )
    if (edit) WorkEntryEditor(e, projects, workers, false, { edit = false }, { onChange(it); edit = false }, { onDelete(); edit = false })
}

@Composable
fun WerkbonScreen(state: AppState, title: String) {
    val ctx = LocalContext.current
    var activePdf by remember { mutableStateOf<File?>(null) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    var weeks by remember { mutableStateOf(WeekStore.load(ctx)) }
    var newEntry by rememberSaveable(stateSaver = OptionalWorkDraftSaver) { mutableStateOf<WorkEntry?>(null) }
    var expenseRevision by remember { mutableStateOf(0) }
    val weekKey = "$year-W$week"
    val entries = weeks[weekKey].orEmpty()
    val expenses = remember(weekKey, expenseRevision) { ExpenseStore.load(ctx)[weekKey].orEmpty() }
    val projects = state.projects.sortedByDescending { it.code }.map { "${it.code} - ${it.name}" }
    val workers = state.workers.map { it.name }
    val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    fun saveEntries(list: List<WorkEntry>) {
        val current = LinkedHashMap(WeekStore.load(ctx)); current[weekKey] = list
        WeekStore.save(ctx, current); weeks = current
    }
    AdmScreen {
        AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
        AdmHero("Haftalık toplam", "${hoursText(entries.sumOf { it.hours() })} saat", "${entries.map { it.project }.distinct().size} proje · ${entries.map { it.worker }.distinct().size} çalışan", Icons.Default.CalendarMonth)
        AdmCard(padding = 0.dp) {
            for (day in 0..4) {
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
                                EntryCard(indexed.value, projects, workers,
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
                    if (day < 4) AdmDivider()
                }
            }
        }
        AdmSection("Werkbon PDF", Icons.Default.PictureAsPdf)
        val pdfProjects = (entries.map { it.project } + expenses.map { it.project }).distinct().sortedDescending()
        if (pdfProjects.isEmpty()) AdmEmpty("Bu hafta henüz boş", "Çalışma veya gider eklediğinde proje PDF’leri burada görünecek.", Icons.Default.Description)
        else AdmCard(padding = 0.dp) {
            pdfProjects.forEachIndexed { index, label ->
                fun generate() {
                    try {
                        PdfMaker.admContextHolder = ctx
                        activePdf = PdfMaker.makePdf(ctx, state, label, entries, ExpenseStore.load(ctx)[weekKey].orEmpty(), year, week).file
                    } catch (e: Exception) { Toast.makeText(ctx, "PDF oluşturulamadı: ${e.message}", Toast.LENGTH_LONG).show() }
                }
                AdmListRow(label, "Werkbon · $year / Hafta $week", Icons.Default.PictureAsPdf,
                    trailing = { IconButton(onClick = { generate() }) { Icon(Icons.Default.MoreVert, "PDF işlemleri", tint = MaterialTheme.colorScheme.primary) } },
                    onClick = { generate() })
                if (index < pdfProjects.lastIndex) AdmDivider()
            }
        }
    }
    newEntry?.let { draft ->
        WorkEntryEditor(draft, projects, workers, true, { newEntry = null }, { saveEntries(entries + it); newEntry = null }, { newEntry = null })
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
