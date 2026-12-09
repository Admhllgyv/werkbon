package com.admtechnics.werkbon

import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Expense(
    val id: String, val day: Int, val project: String, val category: String, val amount: Double, val image: String,
    val receiptDate: String = "", val ocrText: String = ""
)

internal fun expenseJson(entry: Expense): JSONObject = JSONObject().put("id", entry.id).put("day", entry.day)
    .put("project", entry.project).put("category", entry.category).put("amount", entry.amount).put("image", entry.image)
    .put("receiptDate", entry.receiptDate).put("ocrText", entry.ocrText)

internal fun expenseFromJson(item: JSONObject): Expense = Expense(
    item.getString("id"), item.getInt("day"), item.getString("project"), item.getString("category"),
    item.optDouble("amount", 0.0), item.optString("image", ""), item.optString("receiptDate", ""), item.optString("ocrText", "")
)

/** Called only by the explicit proposal-apply button, never by OCR completion. */
internal fun expenseWithReceiptProposal(expense: Expense, fields: ReceiptFields): Expense = expense.copy(
    amount = fields.amount ?: expense.amount,
    receiptDate = fields.receiptDate?.toString() ?: expense.receiptDate,
    ocrText = fields.rawText
)

object ExpenseStore {
    private const val FILE_NAME = "werkbon_expenses.json"
    private val mutableChanges=MutableStateFlow(0L)
    val changes:StateFlow<Long> = mutableChanges
    fun load(ctx: Context): Map<String, List<Expense>> {
        val raw = DataFiles.readText(ctx, FILE_NAME) ?: return emptyMap()
        val json = JSONObject(raw)
        val weeks = LinkedHashMap<String, List<Expense>>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next(); val rows = json.getJSONArray(key)
            weeks[key] = (0 until rows.length()).map { index ->
                expenseFromJson(rows.getJSONObject(index))
            }
        }
        return weeks
    }
    fun save(ctx: Context, weeks: Map<String, List<Expense>>) {
        val json = JSONObject()
        for ((key, entries) in weeks) {
            val rows = JSONArray()
            for (entry in entries) rows.put(expenseJson(entry))
            json.put(key, rows)
        }
        DataFiles.withLock {
            val touched=ProjectActivity.changedLabels(load(ctx),weeks){it.project}
            DataFiles.writeText(ctx, FILE_NAME, json.toString())
            ProjectActivity.record(ctx,touched)
            mutableChanges.value=mutableChanges.value+1
        }
    }
}

fun receiptsDir(ctx: Context): File { val d = File(ctx.filesDir, "receipts"); d.mkdirs(); return d }

fun decodeSampled(file: File, sample: Int): ImageBitmap? {
    val o = BitmapFactory.Options(); o.inSampleSize = sample
    return BitmapFactory.decodeFile(file.absolutePath, o)?.asImageBitmap()
}

private val ExpenseDraftSaver = Saver<Expense?, String>(
    save = { entry -> entry?.let { expenseJson(it).toString() }.orEmpty() },
    restore = { value -> runCatching { expenseFromJson(JSONObject(value)) }.getOrNull() }
)

private data class ReceiptImport(val name: String, val expenseId: String, val sourceUri: String)
private val ReceiptImportSaver = Saver<ReceiptImport?, String>(
    save = { job -> job?.let { JSONObject().put("name", it.name).put("expenseId", it.expenseId).put("sourceUri", it.sourceUri).toString() }.orEmpty() },
    restore = { value -> runCatching { JSONObject(value).let { ReceiptImport(it.getString("name"), it.getString("expenseId"), it.getString("sourceUri")) } }.getOrNull() }
)

@Composable
fun Thumb(file: File) {
    var big by remember { mutableStateOf(false) }
    val small = remember(file.path, file.lastModified()) { decodeSampled(file, 4) }
    if (small != null) Image(small, "Fişi büyüt", Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).clickable { big = true }, contentScale = ContentScale.Crop)
    if (big) {
        val large = remember(file.path, file.lastModified()) { decodeSampled(file, 2) }
        AdmSheet("Fiş görüntüsü", { big = false }) {
            if (large != null) Image(large, "Fiş", Modifier.fillMaxWidth().heightIn(max = 520.dp), contentScale = ContentScale.Fit)
            else AdmEmpty("Görsel açılamadı", "Bu fişin görüntü dosyası bulunamadı.", Icons.Default.BrokenImage)
        }
    }
}

@Composable
fun ExpenseCard(e: Expense, projects: List<String>, cats: List<String>, onChange: (Expense) -> Unit, onCamera: () -> Unit, onGallery: () -> Unit, onFiles: () -> Unit, onDelete: () -> Unit,
    workDate: LocalDate? = null, scanState: ReceiptScanState = ReceiptScanState.Idle, onReadAgain: () -> Unit = {}, imageBusy: Boolean = false, photoLocked:Boolean = false) {
    val ctx = LocalContext.current
    var amountText by rememberSaveable(e.id) { mutableStateOf(if (e.amount == 0.0) "" else fmt(e.amount)) }
    var lastEmittedAmount by rememberSaveable(e.id) { mutableStateOf(e.amount) }
    LaunchedEffect(e.amount) {
        // A proposal can change the amount externally; normal typing must retain "12," etc.
        if (e.amount != lastEmittedAmount) { amountText = fmt(e.amount); lastEmittedAmount = e.amount }
    }
    val receiptDate = ReceiptFieldsParser.parseDateInput(e.receiptDate)
    val dateText = receiptDate?.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) ?: e.receiptDate
    val bankEvidence = (scanState as? ReceiptScanState.Ready)?.fields?.bankTransaction == true
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Picker("Proje", e.project, (projects + e.project).filter { it.isNotBlank() }.distinct(), { onChange(e.copy(project = it)) }, Modifier.fillMaxWidth())
        Picker("Kategori", e.category, (cats + e.category).filter { it.isNotBlank() }.distinct(), { onChange(e.copy(category = it)) }, Modifier.fillMaxWidth())
        AdmField("Tutar (€)", amountText, { value ->
            val clean = value.replace(',', '.')
            if (clean.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                amountText = value
                lastEmittedAmount = clean.toDoubleOrNull() ?: 0.0
                onChange(e.copy(amount = lastEmittedAmount))
            }
        }, modifier = Modifier.testTag("receipt-amount"), icon = Icons.Default.Euro, keyboardType = KeyboardType.Decimal, placeholder = "0,00")
        AdmField(if (bankEvidence) "İşlem tarihi (isteğe bağlı)" else "Fiş tarihi (isteğe bağlı)", dateText, { onChange(e.copy(receiptDate = it)) },
            modifier = Modifier.testTag("receipt-date"), icon = Icons.Default.CalendarToday, placeholder = "GG.AA.YYYY")
        if (e.receiptDate.isNotBlank() && receiptDate == null) {
            Text("Geçerli bir tarih girin: ör. 04.12.2026", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        receiptDateMismatchMessage(receiptDate, workDate)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AdmSection("Fiş fotoğrafı", Icons.Default.AddPhotoAlternate)
        if(photoLocked) Text("Portalın orijinal fiş fotoğrafı korunur.",style=MaterialTheme.typography.bodySmall)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdmAction("Çek", onCamera, Modifier.weight(1f), Icons.Default.PhotoCamera, primary = false, enabled = !imageBusy)
            AdmAction("Galeri", onGallery, Modifier.weight(1f), Icons.Default.PhotoLibrary, primary = false, enabled = !imageBusy)
            AdmAction("Dosya", onFiles, Modifier.weight(1f), Icons.Default.FolderOpen, primary = false, enabled = !imageBusy)
        }
        if (imageBusy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text("Fotoğraf hazırlanıyor…", style = MaterialTheme.typography.bodyMedium)
        }
        if (e.image.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Thumb(File(receiptsDir(ctx), e.image))
                Text("Görüntüyü büyütmek için dokun.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ReceiptReadingPreview(scanState, workDate, { fields -> onChange(expenseWithReceiptProposal(e, fields)) }, onReadAgain)
        }
    }
}

@Composable
internal fun ReceiptReadingPreview(state: ReceiptScanState, workDate: LocalDate?, onApply: (ReceiptFields) -> Unit, onReadAgain: () -> Unit) {
    when (state) {
        ReceiptScanState.Idle -> Unit
        ReceiptScanState.Reading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text("Fiş telefonda okunuyor…", style = MaterialTheme.typography.bodyMedium)
        }
        ReceiptScanState.Failed -> AdmCard {
            Text("Fiş otomatik okunamadı. Fotoğraf korunuyor; tutar ve tarihi elle girebilirsiniz.", style = MaterialTheme.typography.bodySmall)
            AdmAction("Yeniden oku", onReadAgain, icon = Icons.Default.DocumentScanner, primary = false)
        }
        is ReceiptScanState.Ready -> {
            val fields = state.fields
            var showReadText by remember(fields.rawText) { mutableStateOf(false) }
            AdmCard {
                AdmSection(if (fields.bankTransaction) "Banka işleminden okunanlar" else "Fotoğraftan okunanlar",
                    if (fields.bankTransaction) Icons.Default.AccountBalance else Icons.Default.DocumentScanner)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdmStat(if (fields.bankTransaction) "Gider önerisi" else "Toplam önerisi", fields.amount?.let(::money) ?: "—", Icons.Default.Euro, Modifier.weight(1f))
                    AdmStat(if (fields.bankTransaction) "İşlem tarihi" else "Fiş tarihi", fields.receiptDate?.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) ?: "—", Icons.Default.CalendarToday, Modifier.weight(1f))
                }
                fields.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                receiptDateMismatchMessage(fields.receiptDate, workDate)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Kontrol edip uygulayın. Tutar ve tarih alanlarını daha sonra düzenleyebilirsiniz.", style = MaterialTheme.typography.bodySmall)
                AdmAction("Okunan bilgileri kullan", { onApply(fields) }, icon = Icons.Default.Check,
                    enabled = fields.amount != null || fields.receiptDate != null)
                TextButton(onClick = onReadAgain, modifier = Modifier.fillMaxWidth()) { Text("Yeniden oku") }
                if (fields.rawText.isNotBlank()) {
                    TextButton(onClick = { showReadText = !showReadText }, modifier = Modifier.fillMaxWidth()) {
                        Icon(if (showReadText) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (showReadText) "Okunan metni gizle" else "Okunan metni göster")
                    }
                    if (showReadText) SelectionContainer {
                        Text(fields.rawText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("receipt-raw-text"))
                    }
                }
            }
        }
    }
}

@Composable
fun ExpensesSection(state: AppState, key: String, day: Int, openNew:Boolean=false,onQuickOpened:()->Unit={},onUpdated: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope=rememberCoroutineScope()
    val ledgerRevision by ExpenseStore.changes.collectAsState()
    var correctionBusy by remember { mutableStateOf(false) }
    var correctionError by remember { mutableStateOf("") }
    var items by remember(key, day) { mutableStateOf(ExpenseStore.load(ctx)[key].orEmpty().filter { it.day == day }) }
    var draft by rememberSaveable(key, day, stateSaver = ExpenseDraftSaver) { mutableStateOf<Expense?>(null) }
    var originalDraft by rememberSaveable(key, day, stateSaver = ExpenseDraftSaver) { mutableStateOf<Expense?>(null) }
    LaunchedEffect(ledgerRevision,key,day){
        if(draft==null&&!correctionBusy)items=ExpenseStore.load(ctx)[key].orEmpty().filter{it.day==day}
    }
    var confirmDelete by remember { mutableStateOf<Expense?>(null) }
    var pendingFile by rememberSaveable { mutableStateOf("") }
    var pendingId by rememberSaveable { mutableStateOf("") }
    var imageImport by rememberSaveable(key, day, stateSaver = ReceiptImportSaver) { mutableStateOf<ReceiptImport?>(null) }
    val imageBusy = imageImport != null
    var scanState by remember(key, day) { mutableStateOf<ReceiptScanState>(ReceiptScanState.Idle) }
    var scanAttempt by remember(key, day) { mutableIntStateOf(0) }
    val workDate = remember(key, day) { runCatching {
        mondayOf(key.substringBefore("-W").toInt(), key.substringAfter("-W").toInt()).plusDays(day.toLong())
    }.getOrNull() }
    val projects = rememberActiveProjectLabels(state)
    val workRevision by WeekStore.changes.collectAsState()
    val todayProjects=remember(key,day,state.projects,workRevision){
        WeekStore.load(ctx)[key].orEmpty().filter{it.day==day}
            .mapNotNull{e->resolveProject(state,e.project)?.let(TeamProjectKeys::label)}.toSet()
    }
    // Preserve the relevant day's project as the default without reordering the shared picker.
    val defaultProject=projects.firstOrNull{it in todayProjects}?:projects.firstOrNull().orEmpty()
    val cats = state.categories
    LaunchedEffect(openNew){if(openNew){onQuickOpened();if(projects.isNotEmpty()&&cats.isNotEmpty()&&draft==null)draft=Expense(UUID.randomUUID().toString(),day,defaultProject,cats.first(),0.0,"")}}

    fun pendingImage(name: String): File = File(File(ctx.cacheDir, "pending_receipts").apply { mkdirs() }, name)

    LaunchedEffect(imageImport?.name) {
        val job = imageImport ?: return@LaunchedEffect
        try {
            withContext(Dispatchers.IO) {
                ReceiptPhoto.store(ctx.applicationContext, job.name, pendingImage(job.name),
                    job.sourceUri.takeIf { it.isNotBlank() }?.let(android.net.Uri::parse))
            }
            // Read the latest draft so edits made while preparing the image survive.
            if (draft?.id == job.expenseId) draft = draft?.copy(image = job.name, ocrText = "")
            imageImport = null
        } catch (cancelled: CancellationException) {
            // Saved job identity survives recreation. store() serializes any finishing old task
            // and reuses its completed file, so a resumed task cannot compress it twice.
            throw cancelled
        } catch (e: Exception) {
            imageImport = null
            Toast.makeText(ctx, e.message ?: "Fotoğraf hazırlanamadı.", Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(draft?.id, draft?.image, scanAttempt) {
        val target = draft
        when {
            target == null || target.image.isBlank() -> scanState = ReceiptScanState.Idle
            target.ocrText.isNotBlank() -> scanState = ReceiptScanState.Ready(ReceiptFieldsParser.parse(target.ocrText))
            else -> {
                scanState = ReceiptScanState.Reading
                try {
                    val photo = DataFiles.resolve(ctx, "receipts/${target.image}")
                    val fields = ReceiptOcr.read(ctx, photo)
                    val current = draft
                    if (current?.id == target.id && current.image == target.image) {
                        // Retain manual edits made while recognition was running.
                        draft = current.copy(ocrText = fields.rawText)
                        scanState = ReceiptScanState.Ready(fields)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (draft?.id == target.id && draft?.image == target.image) scanState = ReceiptScanState.Failed
                }
            }
        }
    }

    fun update(list: List<Expense>): Boolean {
        return try {
            DataFiles.withLock {
                val all = LinkedHashMap(ExpenseStore.load(ctx))
                val latest=all[key].orEmpty().filter{it.day==day}
                check(latest==items) {
                    items=latest
                    draft=null
                    confirmDelete=null
                    "Fişler değişti. Güncel fişi yeniden açın."
                }
                val changed=items.filterNot{it in list}+list.filterNot{it in items}
                check(changed.none{TeamReceiptCorrection.isPortalSource(it.id)}){"Portal fişi yönetici düzeltmesi üzerinden işlenmeli."}
                TeamCorrectionSync.requireManualWorkAllowed(ctx,null)
                val date=requireNotNull(workDate){"Gider günü okunamadı."}
                val currentState=Store.load(ctx)
                for(expense in (items.filterNot{it in list}+list.filterNot{it in items}))
                    TeamCorrectionSync.checkLedgerInvoice(ctx,currentState,expense.project,date)
                all[key] = (all[key].orEmpty().filter { it.day != day } + list).sortedBy { it.day }
                ExpenseStore.save(ctx, all)
                items = list
            }
            onUpdated(); true
        } catch (e: Exception) {
            Toast.makeText(ctx, "Gider kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show(); false
        }
    }
    fun changeImported(previous:Expense,replacement:Expense?) {
        if(correctionBusy)return
        correctionBusy=true;correctionError=""
        scope.launch {
            try {
                val date=requireNotNull(workDate){"Gider günü okunamadı."}
                TeamReceiptCorrection.changeFromWerkbon(ctx,TeamReceiptCorrection.Located(date,previous),replacement)
                draft=null;originalDraft=null;confirmDelete=null
                Toast.makeText(ctx,"Fiş Werkbon ve portalda güncellendi.",Toast.LENGTH_SHORT).show()
            }catch(cancelled:CancellationException){throw cancelled}
            catch(e:Exception){correctionError=e.message?:"Fiş düzeltmesi tamamlanamadı."}
            finally{
                correctionBusy=false
                if(TeamReceiptCorrection.pending(ctx)){draft=null;originalDraft=null;confirmDelete=null}
                items=ExpenseStore.load(ctx)[key].orEmpty().filter{it.day==day}
                onUpdated()
            }
        }
    }
    fun finishImage(name: String, pending: File, sourceUri: android.net.Uri? = null) {
        val targetId = pendingId
        if (targetId.isBlank() || imageBusy) { pending.delete(); return }
        imageImport = ReceiptImport(name, targetId, sourceUri?.toString().orEmpty())
        pendingId = ""
    }
    fun importImage(uri: android.net.Uri) {
        val name = "r_${UUID.randomUUID()}.jpg"
        finishImage(name, pendingImage(name), uri)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val name = pendingFile
        if (name.isNotEmpty()) {
            val pending = pendingImage(name)
            if (ok) finishImage(name, pending) else pending.delete()
        }
        pendingFile = ""
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { if (it != null) importImage(it) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { if (it != null) importImage(it) }
    fun takePhoto() {
        try {
            val name = "r_${UUID.randomUUID()}.jpg"; val pending = pendingImage(name); pending.createNewFile()
            pendingId = draft?.id.orEmpty(); pendingFile = name
            camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", pending))
        } catch (e: Exception) { Toast.makeText(ctx, "Kamera açılamadı: ${e.message}", Toast.LENGTH_LONG).show() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.isEmpty()) Text("Bu güne ait fiş yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        items.forEach { expense ->
            androidx.compose.runtime.key(expense.id) {
                AdmListRow(expense.category, expense.project, Icons.Default.ReceiptLong,
                    trailing = { Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(money(expense.amount), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        Icon(Icons.Default.ChevronRight, "Fişi düzenle", Modifier.size(20.dp))
                    } }, onClick = { if(!correctionBusy){originalDraft=expense;correctionError="";draft=expense} })
            }
        }
        if (items.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Günlük gider", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(money(items.sumOf { it.amount }), fontWeight = FontWeight.Bold)
        }
        if(correctionError.isNotBlank())Text(correctionError,color=MaterialTheme.colorScheme.error)
        AdmAction("Fiş ekle", { originalDraft=null;correctionError="";draft = Expense(UUID.randomUUID().toString(), day, defaultProject, cats.first(), 0.0, "") },
            icon = Icons.Default.Add, primary = false, enabled = !correctionBusy && projects.isNotEmpty() && cats.isNotEmpty())
        if (cats.isEmpty()) Text("Ayarlar’dan bir gider kategorisi ekleyin.", style = MaterialTheme.typography.bodySmall)
    }
    draft?.let { expense ->
        val imported=TeamReceiptCorrection.isPortalSource(expense.id)
        val exists = items.any { it.id == expense.id }
        AdmSheet(if (exists) "Fişi düzenle" else "Fiş ekle", { if(!correctionBusy){draft=null;originalDraft=null} }, dayTr.getOrElse(day) { "Gider" }) {
            ExpenseCard(expense, (projects+expense.project).distinct(), cats, { draft = it }, { takePhoto() },
                { pendingId = expense.id; gallery.launch("image/*") },
                { pendingId = expense.id; files.launch("*/*") }, { confirmDelete = expense },
                workDate, scanState, { draft = draft?.copy(ocrText = ""); scanAttempt++ }, imageBusy,photoLocked=expense.id.startsWith("team_"))
            if(imported)Text("Fiş tarihi değişirse kayıt ilgili güne ve haftaya taşınır. Orijinal fotoğraf saklanır.",style=MaterialTheme.typography.bodySmall)
            else if(expense.id.startsWith("team_"))Text("Eski kaynak biçimi · değişiklik yalnız telefona kaydedilir.",style=MaterialTheme.typography.bodySmall)
            if(correctionError.isNotBlank())Text(correctionError,color=MaterialTheme.colorScheme.error)
            val parsedReceiptDate = ReceiptFieldsParser.parseDateInput(expense.receiptDate)
            AdmAction(if(correctionBusy)"İşleniyor…" else "Kaydet", {
                val saved = expense.copy(receiptDate = parsedReceiptDate?.toString().orEmpty())
                if(imported){
                    val original=originalDraft
                    if(original==null||original.id!=saved.id)correctionError="Fişi kapatıp güncel kaydı yeniden açın."
                    else if(original==saved){draft=null;originalDraft=null}
                    else changeImported(original,saved)
                }else if (update(if (exists) items.map { if (it.id == expense.id) saved else it } else items + saved)) {draft=null;originalDraft=null}
            }, icon = Icons.Default.Check, enabled = !correctionBusy && !imageBusy && expense.project.isNotBlank() && expense.category.isNotBlank() && expense.amount >= 0.0 && expense.amount.isFinite() &&
                (if(imported)exists&&expense.amount>0&&parsedReceiptDate!=null else expense.receiptDate.isBlank()||parsedReceiptDate!=null))
            if (exists) TextButton(onClick = { confirmDelete = if(imported)originalDraft else expense }, enabled=!correctionBusy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp)); Text("Fişi sil", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    confirmDelete?.let { expense ->
        AdmConfirm("Fiş silinsin mi?", "${expense.category} · ${money(expense.amount)} gideri Werkbon’dan kaldırılacak.", "Sil", {
            if(TeamReceiptCorrection.isPortalSource(expense.id)){confirmDelete=null;changeImported(expense,null)}
            else DataFiles.withLock {
                if (update(items.filterNot { it.id == expense.id })) {
                    if (!expense.id.startsWith("team_")&&expense.image.isNotBlank()&&
                        ExpenseStore.load(ctx).values.flatten().none{it.image==expense.image}) File(receiptsDir(ctx), expense.image).delete()
                    BackupManager.dataChanged(ctx)
                    draft = null; confirmDelete = null
                }
            }
        }, { confirmDelete = null }, destructive = true)
    }
}
