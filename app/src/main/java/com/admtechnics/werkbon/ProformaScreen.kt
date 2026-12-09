package com.admtechnics.werkbon

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

@Composable
internal fun ProformaScreen(
    state: AppState,
    onChange: (AppState) -> Unit,
    title: String,
    onOrderPdf: (() -> Unit)? = null,
    writePdf: ((AdmPdfPages, File) -> Unit)? = null
) {
    val ctx = LocalContext.current
    var activePdf by remember { mutableStateOf<File?>(null) }
    var selectedProject by rememberSaveable { mutableStateOf("") }
    var selectedCustomer by rememberSaveable { mutableStateOf("Tüm müşteriler") }
    var selectedYear by rememberSaveable { mutableStateOf(WeekNav.year) }
    var selectedWeek by rememberSaveable { mutableStateOf(WeekNav.week) }
    var btwRate by rememberSaveable { mutableStateOf(0.0) }
    var note by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var historyFilter by rememberSaveable { mutableStateOf("Tümü") }
    var detail by remember { mutableStateOf<Proforma?>(null) }
    var historyFilterSheet by remember { mutableStateOf(false) }
    var showCalculation by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Proforma?>(null) }
    var pdfOwner by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var formPosition by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf("") }

    val weekKey = "$selectedYear-W$selectedWeek"
    val workRevision by WeekStore.changes.collectAsState()
    val weekData = remember(workRevision,weekKey) { WeekStore.load(ctx)[weekKey].orEmpty() }
    val customerOptions = listOf("Tüm müşteriler") + state.customers.map { it.name }.distinct().sorted()
    val availableProjects = weekData.map { it.project }.distinct().filter {
        selectedCustomer == "Tüm müşteriler" || customerForProject(state, it)?.name == selectedCustomer
    }
    val customer = customerForProject(state, selectedProject)
    val selectedCustomerRecord = state.customers.singleOrNull { it.name == selectedCustomer }
    val needsApproval = customer?.proformaRequired ?: selectedCustomerRecord?.proformaRequired ?: true
    val documentLabel = if (needsApproval) "Proforma" else "Çalışma dökümü"
    val rate = customer?.let { billingRate(it, selectedYear) } ?: 46.61
    val hours = r2(weekData.filter { it.project == selectedProject }.sumOf { it.hours() })
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val expenseSnapshot=remember(expenseRevision,weekKey){ExpenseStore.load(ctx)[weekKey].orEmpty()}
    val expenses = r2(expenseSnapshot.filter { it.project == selectedProject }.sumOf { it.amount })
    val labor = r2(hours * rate)
    val subtotal = r2(labor + expenses)
    val vat = r2(subtotal * btwRate / 100.0)
    val total = r2(subtotal + vat)
    val selectedProjectInfo = resolveProject(state, selectedProject)
    val original = state.proformas.singleOrNull { it.id == editing }
    val existingRecords = state.proformas.filter { it.id != editing && selectedProjectInfo != null && resolveProject(state, it.projectName) == selectedProjectInfo && proformaMatchesCustomer(it, customer) && requiresProforma(state, it) == needsApproval && it.year == selectedYear && it.week == selectedWeek && abs(it.subtotal - subtotal) < .005 }
    val existing = existingRecords.singleOrNull()
    val maxWeek = LocalDate.of(selectedYear, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
    val years = (minOf(2024, selectedYear - 2)..maxOf(2030, LocalDate.now().year + 3)).map { it.toString() }
    val canCreate = !creating && selectedProject.isNotBlank() && selectedProject in availableProjects && customer != null && subtotal > 0 && subtotal.isFinite() && existingRecords.size <= 1 && existing?.testArchived != true &&
        (editing.isBlank() || (original?.canEditLocally() == true && existingRecords.isEmpty()))

    fun makeProforma() {
        if (!canCreate) return
        creating = true
        try {
            DataFiles.withLock {
            TeamCorrectionSync.requireFinancialStable(ctx)
            check(WeekStore.load(ctx)[weekKey].orEmpty()==weekData&&ExpenseStore.load(ctx)[weekKey].orEmpty()==expenseSnapshot) { "Saatler veya fişler güncellendi; tutarı yeniden kontrol edin." }
            val cached = existing?.let { originalProformaPdf(ctx, it) }.takeIf { editing.isBlank() }
            if (cached != null) {
                pdfOwner = existing?.id.orEmpty()
                activePdf = cached
                message = "Bu döneme ait kayıtlı belge açıldı."
            } else {
                val pdf = createProformaPdfFile(ctx, state, selectedProject, selectedYear, selectedWeek, hours, rate, labor, expenses, subtotal, btwRate, vat, total, note, writePdf)
                if (existing == null) {
                    val record = Proforma(
                        original?.id ?: UUID.randomUUID().toString(), selectedProject,
                        original?.date ?: SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date()),
                        listOf(ProformaItem("Uren", hours, rate), ProformaItem("Kosten", 1.0, expenses)),
                        note = note.trim(), year = selectedYear, week = selectedWeek, subtotal = subtotal, approvalRequired = needsApproval, customerVat = customer?.btw.orEmpty().filter { it.isLetterOrDigit() }.uppercase(), vatRate = btwRate
                    )
                    val generated = DocumentStore.record(ctx, if (needsApproval) DocumentType.PROFORMA else DocumentType.WORK_STATEMENT,
                        selectedProjectInfo?.code ?: error("Proje bulunamadı"), selectedProject,
                        selectedYear, selectedWeek, pdf, record.id)
                    val savedPdf = DocumentStore.file(ctx, generated) ?: error("PDF doğrulanamadı.")
                    val updated = record.copy(pdfId = generated.id)
                    onChange(state.copy(proformas = if (original == null) state.proformas + updated
                        else state.proformas.map { if (it.id == editing) updated else it }))
                    editing = ""
                    pdfOwner = updated.id
                    activePdf = savedPdf
                    message = "$documentLabel ve PDF dosyası kaydedildi."
                } else {
                    // Older backups contain line items but no VAT snapshot or original PDF.
                    // This is a new preview from the form; never label it the original document.
                    val generated = DocumentStore.record(ctx, if (needsApproval) DocumentType.PROFORMA else DocumentType.WORK_STATEMENT,
                        resolveProject(state, selectedProject)?.code ?: error("Proje bulunamadı"), selectedProject,
                        selectedYear, selectedWeek, pdf)
                    pdfOwner = existing.id
                    activePdf = DocumentStore.file(ctx, generated) ?: pdf
                    message = "Kayıt geçmişte mevcut. PDF, formdaki güncel bilgiler ve BTW oranıyla yeniden oluşturuldu."
                }
            }
            }
        } catch (e: Exception) {
            Toast.makeText(ctx, "$documentLabel oluşturulamadı: ${e.message.orEmpty()}", Toast.LENGTH_LONG).show()
        } finally { creating = false }
    }

    key(formPosition) {
        AdmScreen {
            AdmCard {
                AdmSection(if (editing.isNotBlank()) "Belgeyi düzenle" else if (needsApproval) "Yeni proforma" else "Yeni çalışma dökümü", Icons.Default.Description)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Picker("Yıl", selectedYear.toString(), years, { selectedYear = it.toInt(); selectedWeek = selectedWeek.coerceAtMost(LocalDate.of(selectedYear, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)); selectedProject = "" }, Modifier.weight(1f))
                    Picker("Hafta", selectedWeek.toString(), (1..maxWeek).map { it.toString() }, { selectedWeek = it.toInt(); selectedProject = "" }, Modifier.weight(1f))
                }
                Picker("Müşteri", selectedCustomer, customerOptions, { selectedCustomer = it; selectedProject = "" }, Modifier.fillMaxWidth())
                Picker("Proje", selectedProject.ifBlank { "Proje seçin" }, availableProjects, { selectedProject = it }, Modifier.fillMaxWidth())
                AdmField("", note, { note = it.take(140) }, icon = Icons.Default.Notes, placeholder = "Açıklama (isteğe bağlı)")
                if (!needsApproval) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FinanceStatus("Onay gerekmiyor")
                        Text("İsteğe bağlı çalışma dökümü", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (selectedProject.isNotBlank()) {
                    AdmListRow("Toplam · ${money(total)}", "${hoursText(hours)} saat · BTW %${btwRate.toInt()} · Hesabı görüntüle", Icons.Default.Calculate, onClick = { showCalculation = true })
                }
                if (selectedProject.isNotBlank() && customer == null) FinanceNotice("Projeye bağlı müşteri bulunamadı. Projeler ekranındaki müşteri seçimini kontrol edin.", true)
                if (editing.isNotBlank() && existingRecords.isNotEmpty())
                    FinanceNotice("Bu proje, dönem ve tutar için başka bir kayıt var.", true)
                if (existingRecords.size > 1) FinanceNotice("Bu dönem ve tutar için birden fazla kayıt var. Belge listesi ve test arşivini kontrol edin.", true)
                if(existing?.testArchived==true) FinanceNotice("Bu belgenin kayıtlı kopyası test arşivinde. Yeniden oluşturmak yerine arşivden geri getirin.",true)
                if (availableProjects.isEmpty()) Text("Seçilen hafta ve müşteri için çalışma kaydı yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AdmAction(if (creating) "PDF hazırlanıyor…" else if (editing.isNotBlank()) "Değişiklikleri kaydet" else if (existing != null && originalProformaPdf(ctx, existing) != null) (if (needsApproval) "Kayıtlı proformayı aç" else "Kayıtlı dökümü aç") else (if (needsApproval) "Proforma oluştur" else "Çalışma dökümü oluştur"), { makeProforma() }, Modifier.fillMaxWidth(), Icons.Default.PictureAsPdf, enabled = canCreate)
                if (editing.isNotBlank()) AdmAction("Düzenlemeyi iptal et", {
                    editing = ""; selectedProject = ""; note = ""; btwRate = 0.0
                }, primary = false)
            }
            AdmCard(padding=0.dp) { BestellingInboxPanel(state,enabled=!creating,onLocalPdf=onOrderPdf) }
            if (message.isNotBlank()) FinanceNotice(message)
            AdmSection("Belge listesi", Icons.Default.History, if (state.visibleProformas.isEmpty()) null else historyFilter) { historyFilterSheet = true }
            if(state.proformas.any{it.testArchived})Text("${state.proformas.count{it.testArchived}} test belgesi arşivde · Ayarlar → Billit entegrasyonu → Test kayıtları",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.visibleProformas.isEmpty()) AdmEmpty("Henüz belge yok", "Bir hafta ve proje seçerek proforma veya çalışma dökümü hazırlayın.", Icons.Default.Description)
            else {
                if (state.visibleProformas.size > 6) AdmField("", query, { query = it }, icon = Icons.Default.Search, placeholder = "Proje veya referans ara")
                val records = state.visibleProformas.asReversed().filter {
                    ("${it.projectName} ${it.reference} ${it.year} ${it.week}".contains(query, true)) &&
                        (historyFilter == "Tümü" || proformaStatusLabel(state, it) == historyFilter)
                }
                if (records.isEmpty()) AdmEmpty("Sonuç bulunamadı", "Aramayı veya durum filtresini değiştirin.", Icons.Default.SearchOff)
                else AdmCard(padding = 0.dp) {
                    records.forEachIndexed { index, record ->
                        if (index > 0) AdmDivider()
                        AdmListRow(record.projectName, "${record.year} · Hafta ${record.week} · ${proformaStatusLabel(state, record)}", Icons.Default.PictureAsPdf, trailing = {
                            FinanceTrailing(record.subtotal)
                        }, onClick = { detail = record })
                    }
                }
            }
        }
    }

    if (historyFilterSheet) AdmSheet("Belge durumu", { historyFilterSheet = false }) {
        AdmCard(padding = 0.dp) {
            listOf("Tümü", "Onay bekliyor", "Onaylandı", "Onay gerekmiyor", "Faturalandı").forEachIndexed { index, status ->
                if (index > 0) AdmDivider()
                AdmListRow(status, icon = if (status == historyFilter) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    onClick = { historyFilter = status; historyFilterSheet = false })
            }
        }
    }
    if (showCalculation) AdmSheet("$documentLabel hesabı", { showCalculation = false }, "$selectedYear · Hafta $selectedWeek") {
        FinanceSummary(hours, rate, expenses)
        Picker("BTW", "%${btwRate.toInt()}", listOf("%0", "%9", "%21"), { btwRate = it.removePrefix("%").toDouble() }, Modifier.fillMaxWidth())
        AdmCard {
            FinanceAmountRow("İşçilik · ${hoursText(hours)} × ${money(rate)}", labor, Icons.Default.Schedule)
            FinanceAmountRow("Giderler", expenses, Icons.Default.Receipt)
            AdmDivider()
            FinanceAmountRow("Ara toplam", subtotal)
            FinanceAmountRow("BTW · %${btwRate.toInt()}", vat)
            FinanceAmountRow("Toplam", total, strong = true)
        }
        if (existing != null && originalProformaPdf(ctx, existing) != null) FinanceNotice("Bu dönem ve tutar için kayıtlı PDF var. Oluştur düğmesi kayıtlı dosyayı açar.")
        AdmAction("Tamam", { showCalculation = false }, Modifier.fillMaxWidth(), Icons.Default.Check)
    }

    detail?.let { record ->
        val pdf = originalProformaPdf(ctx, record)
        AdmSheet("${proformaDocumentLabel(state, record)} ayrıntıları", { detail = null }, "${record.year} · Hafta ${record.week}") {
            FinanceStatus(proformaStatusLabel(state, record), record.invoiceNumber.isNotBlank())
            Text(record.projectName, style = MaterialTheme.typography.titleMedium)
            Text(record.date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (record.note.isNotBlank()) Text(record.note, style = MaterialTheme.typography.bodyMedium)
            record.items.forEach { item ->
                FinanceAmountRow(if (item.description == "Uren") "İşçilik · ${hoursText(item.quantity)} saat" else if (item.description == "Kosten") "Giderler" else item.description, r2(item.quantity * item.price))
            }
            AdmDivider()
            FinanceAmountRow("Kaydedilen ara toplam", record.subtotal, strong = true)
            if (record.reference.isNotBlank()) FinanceNotice("Referans: ${record.reference}")
            if (record.invoiceNumber.isNotBlank()) FinanceNotice("Fatura: ${record.invoiceNumber}")
            if (pdf != null) AdmAction("PDF işlemleri", { detail = null; pdfOwner = record.id; activePdf = pdf }, Modifier.fillMaxWidth(), Icons.Default.PictureAsPdf)
            else {
                FinanceNotice("Bu eski kaydın orijinal PDF dosyası saklanmamış. Dönemi forma yükleyip güncel bilgilerle yeni bir PDF oluşturabilirsiniz.")
                AdmAction("Dönemi forma yükle", {
                    selectedYear = record.year.takeIf { it > 0 } ?: selectedYear
                    selectedWeek = record.week.takeIf { it in 1..53 } ?: selectedWeek
                    selectedCustomer = "Tüm müşteriler"; selectedProject = record.projectName; note = record.note
                    detail = null; formPosition++
                    message = "Yeniden oluşturulacak PDF için müşteri, tutar ve BTW oranını kontrol edin."
                }, Modifier.fillMaxWidth(), Icons.Default.Edit, primary = false)
            }
            if (record.canEditLocally()) {
                AdmAction("Düzenle", {
                    editing = record.id
                    selectedYear = record.year.takeIf { it in 1900..9999 } ?: selectedYear
                    selectedWeek = record.week.takeIf { it in 1..53 } ?: selectedWeek
                    selectedCustomer = "Tüm müşteriler"; selectedProject = record.projectName
                    note = record.note; btwRate = record.vatRate ?: 0.0
                    detail = null; formPosition++
                }, icon = Icons.Default.Edit, primary = false)
                AdmAction("Sil", { detail = null; deleting = record }, icon = Icons.Default.DeleteOutline, primary = false)
            }
            AdmAction("Kapat", { detail = null }, Modifier.fillMaxWidth(), primary = false)
        }
    }
    deleting?.let { record ->
        AdmConfirm("Belgeyi sil", "Belge aktif listeden kaldırılacak. Saklanan PDF kopyası korunur.", "Sil",
            onDismiss = { deleting = null }, destructive = true, onConfirm = {
                if (state.proformas.singleOrNull { it.id == record.id }?.canEditLocally() == true) {
                    onChange(state.copy(proformas = state.proformas.filterNot { it.id == record.id }))
                    if (editing == record.id) editing = ""
                }
                deleting = null
            })
    }
    activePdf?.let { file ->
        PdfActionDialog(file, onExport = {
            onChange(state.copy(proformas = state.proformas.map {
                if (it.id == pdfOwner) it.copy(exported = true) else it
            }))
        }) { activePdf = null; pdfOwner = "" }
    }
}

// New ADM Industrial document layout; previously archived originals remain unchanged.
internal fun createProformaPdfFile(
    ctx: Context, state: AppState, projectFullName: String, year: Int, week: Int,
    totalHours: Double, rate: Double, totalLabor: Double, totalExpenses: Double,
    subtotal: Double, btwRate: Double, btwAmount: Double, grandTotal: Double,
    note: String = "",
    writePdf: ((AdmPdfPages, File) -> Unit)? = null
): File {
    val safeName = projectFullName.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(90)
    val file = File(ctx.filesDir, "Proforma_"+safeName+"_"+year+"_W"+week+".pdf")
    AdmProformaPdf.pages(ctx,state,projectFullName,year,week,totalHours,rate,totalLabor,totalExpenses,
        subtotal,btwRate,btwAmount,grandTotal,note).use { plan ->
        if (writePdf == null) DataFiles.write(ctx,file.name) { output -> plan.write(output) }
        else writePdf(plan, file)
    }
    return file
}

fun showProformaPdfOptions(ctx: Context, file: File) {
    val options = arrayOf("👁️ Görüntüle", "İndir (Kaydet)", "Paylaş")
    android.app.AlertDialog.Builder(ctx).setTitle("Proforma PDF İşlemleri").setItems(options) { _, which ->
        when (which) {
            0 -> {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, "application/pdf"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY) }
                ctx.startActivity(intent)
            }
            1 -> {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                ctx.startActivity(Intent.createChooser(intent, "Proforma PDF Kaydet/Gönder"))
            }
            2 -> {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                ctx.startActivity(Intent.createChooser(intent, "Proforma PDF Paylaş"))
            }
        }
    }.show()
}
