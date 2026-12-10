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
    val receiptDate: String = "", val ocrText: String = "",
    val ocrAlternatives: List<String> = emptyList()
)

internal fun expenseJson(entry: Expense): JSONObject = JSONObject().put("id", entry.id).put("day", entry.day)
    .put("project", entry.project).put("category", entry.category).put("amount", entry.amount).put("image", entry.image)
    .put("receiptDate", entry.receiptDate).put("ocrText", entry.ocrText)
    .apply { if(entry.ocrAlternatives.isNotEmpty())put("ocrAlternatives",JSONArray(entry.ocrAlternatives)) }

internal fun expenseFromJson(item: JSONObject): Expense = Expense(
    item.getString("id"), item.getInt("day"), item.getString("project"), item.getString("category"),
    item.optDouble("amount", 0.0), item.optString("image", ""), item.optString("receiptDate", ""), item.optString("ocrText", ""),
    item.optJSONArray("ocrAlternatives")?.let{rows->(0 until minOf(rows.length(),ReceiptOcrEvidence.MAX_READINGS-1)).map{rows.getString(it).take(ReceiptOcrEvidence.MAX_TEXT)}}.orEmpty()
)

/** Called only by the explicit proposal-apply button, never by OCR completion. */
internal fun expenseWithReceiptProposal(expense: Expense, fields: ReceiptFields): Expense = expense.copy(
    amount = fields.amount ?: expense.amount,
    receiptDate = fields.receiptDate?.toString() ?: expense.receiptDate,
    ocrText = fields.rawText,
    ocrAlternatives = fields.alternativeTexts
)

internal fun receiptWorkDate(key:String,day:Int):LocalDate =
    mondayOf(key.substringBefore("-W").toInt(),key.substringAfter("-W").toInt()).plusDays(day.toLong())

internal fun localReceiptAllocation(key:String,expense:Expense,routeByDate:Boolean):Pair<String,Expense>{
    if(!routeByDate)return key to expense
    val date=requireNotNull(ReceiptFieldsParser.parseDateInput(expense.receiptDate)){"Fiş tarihi gerekli."}
    return TeamImport.weekKey(date) to expense.copy(day=date.dayOfWeek.value-1,receiptDate=date.toString())
}

/** Autofill only a new untouched draft with clear evidence; never writes the ledger. */
internal fun autofillNewReceipt(current:Expense,scanStarted:Expense,fields:ReceiptFields):Expense{
    val amount=fields.amount?.takeIf{it.isFinite()&&it>=0&&!fields.amountAmbiguous&&!fields.usedUnlabelledAmount&&
        !fields.creditOrRefund&&!fields.bankPending&&!fields.bankIncoming&&(fields.currency==null||fields.currency=="EUR")}
    val date=fields.receiptDate?.takeUnless{fields.dateAmbiguous||fields.bankPurchaseDateUnverified}
    return current.copy(
        amount=if(current.amount==0.0&&scanStarted.amount==0.0)amount?:current.amount else current.amount,
        receiptDate=if(current.receiptDate.isBlank()&&scanStarted.receiptDate.isBlank())date?.toString()?:current.receiptDate else current.receiptDate,
        ocrText=fields.rawText,ocrAlternatives=fields.alternativeTexts)
}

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
        Picker("Proje", e.project, (projects + e.project).filter { it.isNotBlank() }.distinct(), { onChange(e.copy(project = it)) }, Modifier.fillMaxWidth().testTag("receipt-project-picker"))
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
            Text("Fiş telefonda okunuyor ve kontrol ediliyor…", style = MaterialTheme.typography.bodyMedium)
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
                    AdmStat(if (fields.bankBookingDate != null) "Alışveriş tarihi" else if (fields.bankTransaction) "İşlem tarihi" else "Fiş tarihi", fields.receiptDate?.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) ?: "—", Icons.Default.CalendarToday, Modifier.weight(1f))
                }
                if(fields.alternativeTexts.isNotEmpty())Text("Birden fazla yerel okuma karşılaştırıldı.",style=MaterialTheme.typography.bodySmall)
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
fun ExpensesSection(state: AppState, key: String, day: Int, openNew:Boolean=false,onQuickOpened:()->Unit={},
    weekly:Boolean=false,initialExpenseId:String?=null,onEditorClosed:()->Unit={},onUpdated: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope=rememberCoroutineScope()
    val ledgerRevision by ExpenseStore.changes.collectAsState()
    var correctionBusy by remember { mutableStateOf(false) }
    var correctionError by remember { mutableStateOf("") }
    fun visibleRows(all:Map<String,List<Expense>>)=all[key].orEmpty().filter{weekly||it.day==day}
    var items by remember(key,day,weekly){mutableStateOf(visibleRows(ExpenseStore.load(ctx)))}
    var draft by rememberSaveable(key,day,weekly,initialExpenseId,stateSaver=ExpenseDraftSaver){
        mutableStateOf(items.singleOrNull{it.id==initialExpenseId})
    }
    var originalDraft by rememberSaveable(key,day,weekly,initialExpenseId,stateSaver=ExpenseDraftSaver){
        mutableStateOf(items.singleOrNull{it.id==initialExpenseId})
    }
    LaunchedEffect(ledgerRevision,key,day,weekly){
        if(draft==null&&!correctionBusy)items=visibleRows(ExpenseStore.load(ctx))
    }
    LaunchedEffect(draft?.id,correctionBusy){
        if(initialExpenseId!=null&&draft==null&&!correctionBusy)onEditorClosed()
    }
    var confirmDelete by remember { mutableStateOf<Expense?>(null) }
    var pendingFile by rememberSaveable { mutableStateOf("") }
    var pendingId by rememberSaveable { mutableStateOf("") }
    var imageImport by rememberSaveable(key, day, stateSaver = ReceiptImportSaver) { mutableStateOf<ReceiptImport?>(null) }
    val imageBusy = imageImport != null
    var scanState by remember(key, day) { mutableStateOf<ReceiptScanState>(ReceiptScanState.Idle) }
    var scanAttempt by remember(key, day) { mutableIntStateOf(0) }
    val workDate = remember(key,day){runCatching{receiptWorkDate(key,day)}.getOrNull()}
    val projects = rememberActiveProjectLabels(state)
    val workRevision by WeekStore.changes.collectAsState()
    val todayProjects=remember(key,day,state.projects,workRevision){
        WeekStore.load(ctx)[key].orEmpty().filter{it.day==day}
            .mapNotNull{e->resolveProject(state,e.project)?.let(TeamProjectKeys::label)}.toSet()
    }
    // Preserve the relevant day's project as the default without reordering the shared picker.
    val defaultProject=if(weekly)projects.firstOrNull().orEmpty() else projects.firstOrNull{it in todayProjects}?:projects.firstOrNull().orEmpty()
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
            if (draft?.id == job.expenseId) draft = draft?.copy(image = job.name, ocrText = "",ocrAlternatives=emptyList())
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
            target.ocrText.isNotBlank() -> scanState = ReceiptScanState.Ready(ReceiptOcrEvidence.resolve(listOf(target.ocrText)+target.ocrAlternatives))
            else -> {
                scanState = ReceiptScanState.Reading
                try {
                    val photo = DataFiles.resolve(ctx, "receipts/${target.image}")
                    val fields = ReceiptOcr.read(ctx, photo,thorough=scanAttempt>0)
                    val current = draft
                    if (current?.id == target.id && current.image == target.image) {
                        // Retain manual edits made while recognition was running.
                        draft=if(weekly&&originalDraft==null)autofillNewReceipt(current,target,fields)
                            else current.copy(ocrText=fields.rawText,ocrAlternatives=fields.alternativeTexts)
                        scanState = ReceiptScanState.Ready(fields)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (draft?.id == target.id && draft?.image == target.image) scanState = ReceiptScanState.Failed
                }
            }
        }
    }

    fun update(previous:Expense?,replacement:Expense?,routeByDate:Boolean=false):Boolean {
        return try{
            var destination:String?=null
            DataFiles.withLock{
                val all=LinkedHashMap(ExpenseStore.load(ctx))
                val id=previous?.id?:requireNotNull(replacement).id
                val matching=all.flatMap{(period,rows)->rows.filter{it.id==id}.map{period to it}}
                check(if(previous==null)matching.isEmpty() else matching==listOf(key to previous)){
                    "Fiş değişti veya aynı kimlik birden fazla kayıtta var. Güncel fişi yeniden açın."
                }
                check(!TeamReceiptCorrection.isPortalSource(id)){"Portal fişi yönetici düzeltmesi üzerinden işlenmeli."}
                check(replacement==null||replacement.id==id){"Fiş kimliği değiştirilemez."}
                TeamCorrectionSync.requireManualWorkAllowed(ctx,null)
                val currentState=Store.load(ctx)
                if(previous!=null)TeamCorrectionSync.checkLedgerInvoice(ctx,currentState,previous.project,receiptWorkDate(key,previous.day))
                val target=replacement?.let{localReceiptAllocation(key,it,routeByDate)}
                if(target!=null)TeamCorrectionSync.checkLedgerInvoice(ctx,currentState,target.second.project,receiptWorkDate(target.first,target.second.day))
                if(previous!=null)all[key]=all[key].orEmpty().filterNot{it.id==id}
                if(target!=null){
                    all[target.first]=(all[target.first].orEmpty()+target.second).sortedBy{it.day}
                    destination=target.first
                }
                ExpenseStore.save(ctx,all)
                items=visibleRows(all)
            }
            if(destination!=null&&destination!=key)Toast.makeText(ctx,"Fiş $destination haftasına kaydedildi.",Toast.LENGTH_LONG).show()
            onUpdated();true
        }catch(e:Exception){
            Toast.makeText(ctx,"Gider kaydedilemedi: ${e.message}",Toast.LENGTH_LONG).show();false
        }
    }
    fun changeImported(previous:Expense,replacement:Expense?) {
        if(correctionBusy)return
        correctionBusy=true;correctionError=""
        scope.launch {
            try {
                val date=receiptWorkDate(key,previous.day)
                TeamReceiptCorrection.changeFromWerkbon(ctx,TeamReceiptCorrection.Located(date,previous),replacement)
                draft=null;originalDraft=null;confirmDelete=null
                Toast.makeText(ctx,"Fiş Werkbon ve portalda güncellendi.",Toast.LENGTH_SHORT).show()
            }catch(cancelled:CancellationException){throw cancelled}
            catch(e:Exception){correctionError=e.message?:"Fiş düzeltmesi tamamlanamadı."}
            finally{
                correctionBusy=false
                if(TeamReceiptCorrection.pending(ctx)){draft=null;originalDraft=null;confirmDelete=null}
                items=visibleRows(ExpenseStore.load(ctx))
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

    if(initialExpenseId==null)Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(items.isEmpty())Text(if(weekly)"Bu haftaya ait fiş yok." else "Bu güne ait fiş yok.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        items.sortedWith(compareBy<Expense>{it.day}.thenBy{it.id}).forEach{expense->
            androidx.compose.runtime.key(expense.id) {
                val date=receiptWorkDate(key,expense.day).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                AdmListRow(expense.category,if(weekly)"$date · ${expense.project}" else expense.project,Icons.Default.ReceiptLong,
                    trailing={Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        if(weekly&&expense.image.isNotBlank())Thumb(File(receiptsDir(ctx),expense.image))
                        Text(money(expense.amount),color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
                        Icon(Icons.Default.ChevronRight,"Fişi düzenle",Modifier.size(20.dp))
                    }},onClick={if(!correctionBusy){originalDraft=expense;correctionError="";draft=expense}})
            }
        }
        if (items.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if(weekly)"Haftalık toplam gider" else "Günlük gider", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(money(items.sumOf { it.amount }), fontWeight = FontWeight.Bold)
        }
        if(correctionError.isNotBlank())Text(correctionError,color=MaterialTheme.colorScheme.error)
        AdmAction(if(weekly)"Fiş ekle / tara" else "Fiş ekle", { originalDraft=null;correctionError="";draft = Expense(UUID.randomUUID().toString(), day, defaultProject, cats.first(), 0.0, "") },
            icon = Icons.Default.Add, primary = false, enabled = !correctionBusy && projects.isNotEmpty() && cats.isNotEmpty())
        if (cats.isEmpty()) Text("Ayarlar’dan bir gider kategorisi ekleyin.", style = MaterialTheme.typography.bodySmall)
    }
    draft?.let { expense ->
        val imported=TeamReceiptCorrection.isPortalSource(expense.id)
        val exists=originalDraft?.id==expense.id
        val parsedReceiptDate=ReceiptFieldsParser.parseDateInput(expense.receiptDate)
        val ledgerDate=receiptWorkDate(key,originalDraft?.day?:expense.day)
        val changedReceiptDate=parsedReceiptDate!=ReceiptFieldsParser.parseDateInput(originalDraft?.receiptDate.orEmpty())
        var moveToReceiptDate by rememberSaveable(expense.id){mutableStateOf(false)}
        val routeByDate=!imported&&parsedReceiptDate!=null&&(moveToReceiptDate||weekly&&(!exists||changedReceiptDate))
        AdmSheet(if(exists)"Fişi düzenle" else "Fiş ekle",{if(!correctionBusy){draft=null;originalDraft=null}},
            if(weekly&&!exists)"Tarih ve tutarı kontrol edip kaydedin" else ledgerDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))){
            ExpenseCard(expense, (projects+expense.project).distinct(), cats, { draft = it }, { takePhoto() },
                { pendingId = expense.id; gallery.launch("image/*") },
                { pendingId = expense.id; files.launch("*/*") }, { confirmDelete = expense },
                if(weekly||routeByDate||imported)null else workDate,scanState,{draft=draft?.copy(ocrText="",ocrAlternatives=emptyList());scanAttempt++},imageBusy,photoLocked=expense.id.startsWith("team_"))
            if(!imported&&parsedReceiptDate!=null&&parsedReceiptDate!=ledgerDate&&!routeByDate){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked=moveToReceiptDate,onCheckedChange={moveToReceiptDate=it})
                    Text("Fişi okunan / seçilen tarihin gününe taşı",style=MaterialTheme.typography.bodySmall)
                }
            }
            if(routeByDate)Text("Kayıt günü: "+parsedReceiptDate?.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))+" · ilgili haftaya kaydedilir.",style=MaterialTheme.typography.bodySmall)
            if(weekly&&!exists&&parsedReceiptDate==null)Text("Okunan tarihi kontrol edin veya elle girin. Tarihsiz haftalık fiş kaydedilmez.",style=MaterialTheme.typography.bodySmall)
            if(imported)Text("Fiş tarihi değişirse kayıt ilgili güne ve haftaya taşınır. Orijinal fotoğraf saklanır.",style=MaterialTheme.typography.bodySmall)
            else if(expense.id.startsWith("team_"))Text("Eski kaynak biçimi · değişiklik yalnız telefona kaydedilir.",style=MaterialTheme.typography.bodySmall)
            if(correctionError.isNotBlank())Text(correctionError,color=MaterialTheme.colorScheme.error)
            AdmAction(if(correctionBusy)"İşleniyor…" else "Kaydet", {
                val saved = expense.copy(receiptDate = parsedReceiptDate?.toString().orEmpty())
                if(imported){
                    val original=originalDraft
                    if(original==null||original.id!=saved.id)correctionError="Fişi kapatıp güncel kaydı yeniden açın."
                    else if(original==saved){draft=null;originalDraft=null}
                    else changeImported(original,saved)
                }else if(update(originalDraft,saved,routeByDate)){draft=null;originalDraft=null}
            }, icon = Icons.Default.Check, enabled = !correctionBusy && !imageBusy && expense.project.isNotBlank() && expense.category.isNotBlank() && expense.amount >= 0.0 && expense.amount.isFinite() &&
                (if(imported)exists&&expense.amount>0&&parsedReceiptDate!=null else if(weekly&&!exists)parsedReceiptDate!=null else expense.receiptDate.isBlank()||parsedReceiptDate!=null))
            if (exists) TextButton(onClick = { confirmDelete=originalDraft }, enabled=!correctionBusy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp)); Text("Fişi sil", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    confirmDelete?.let { expense ->
        AdmConfirm("Fiş silinsin mi?", "${expense.category} · ${money(expense.amount)} gideri Werkbon’dan kaldırılacak.", "Sil", {
            if(TeamReceiptCorrection.isPortalSource(expense.id)){confirmDelete=null;changeImported(expense,null)}
            else DataFiles.withLock {
                if(update(expense,null)){
                    if (!expense.id.startsWith("team_")&&expense.image.isNotBlank()&&
                        ExpenseStore.load(ctx).values.flatten().none{it.image==expense.image}) File(receiptsDir(ctx), expense.image).delete()
                    BackupManager.dataChanged(ctx)
                    draft = null; confirmDelete = null
                }
            }
        }, { confirmDelete = null }, destructive = true)
    }
}
