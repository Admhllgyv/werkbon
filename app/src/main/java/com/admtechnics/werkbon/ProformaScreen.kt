package com.admtechnics.werkbon

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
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
fun ProformaScreen(state: AppState, onChange: (AppState) -> Unit, title: String) {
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
    val expenses = r2(ExpenseStore.load(ctx)[weekKey].orEmpty().filter { it.project == selectedProject }.sumOf { it.amount })
    val labor = r2(hours * rate)
    val subtotal = r2(labor + expenses)
    val vat = r2(subtotal * btwRate / 100.0)
    val total = r2(subtotal + vat)
    val selectedProjectInfo = resolveProject(state, selectedProject)
    val existingRecords = state.proformas.filter { selectedProjectInfo != null && resolveProject(state, it.projectName) == selectedProjectInfo && proformaMatchesCustomer(it, customer) && requiresProforma(state, it) == needsApproval && it.year == selectedYear && it.week == selectedWeek && abs(it.subtotal - subtotal) < .005 }
    val existing = existingRecords.singleOrNull()
    val maxWeek = LocalDate.of(selectedYear, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
    val years = (minOf(2024, selectedYear - 2)..maxOf(2030, LocalDate.now().year + 3)).map { it.toString() }
    val canCreate = !creating && selectedProject.isNotBlank() && selectedProject in availableProjects && customer != null && subtotal > 0 && subtotal.isFinite() && existingRecords.size <= 1 && existing?.testArchived != true

    fun makeProforma() {
        if (!canCreate) return
        creating = true
        try {
            DataFiles.withLock {
            TeamCorrectionSync.requireFinancialStable(ctx)
            check(WeekStore.load(ctx)[weekKey].orEmpty()==weekData) { "Saatler güncellendi; tutarı yeniden kontrol edin." }
            val cached = existing?.let { originalProformaPdf(ctx, it) }
            if (cached != null) {
                activePdf = cached
                message = "Bu döneme ait kayıtlı belge açıldı."
            } else {
                val pdf = createProformaPdfFile(ctx, state, selectedProject, selectedYear, selectedWeek, hours, rate, labor, expenses, subtotal, btwRate, vat, total, note)
                if (existing == null) {
                    val record = Proforma(
                        UUID.randomUUID().toString(), selectedProject,
                        SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date()),
                        listOf(ProformaItem("Uren", hours, rate), ProformaItem("Kosten", 1.0, expenses)),
                        note = note.trim(), year = selectedYear, week = selectedWeek, subtotal = subtotal, approvalRequired = needsApproval, customerVat = customer?.btw.orEmpty().filter { it.isLetterOrDigit() }.uppercase()
                    )
                    val savedPdf = cachedProformaPdf(ctx, record.id)
                    val relativeCache = "proforma_pdfs/${savedPdf.name}"
                    DataFiles.write(ctx, relativeCache) { output -> pdf.inputStream().use { it.copyTo(output) } }
                    DocumentStore.record(ctx, if (needsApproval) DocumentType.PROFORMA else DocumentType.WORK_STATEMENT,
                        resolveProject(state, selectedProject)?.code ?: error("Proje bulunamadı"), selectedProject,
                        selectedYear, selectedWeek, savedPdf, record.id)
                    onChange(state.copy(proformas = state.proformas + record))
                    activePdf = savedPdf
                    message = "$documentLabel ve PDF dosyası kaydedildi."
                } else {
                    // Older backups contain line items but no VAT snapshot or original PDF.
                    // This is a new preview from the form; never label it the original document.
                    val generated = DocumentStore.record(ctx, if (needsApproval) DocumentType.PROFORMA else DocumentType.WORK_STATEMENT,
                        resolveProject(state, selectedProject)?.code ?: error("Proje bulunamadı"), selectedProject,
                        selectedYear, selectedWeek, pdf)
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
                AdmSection(if (needsApproval) "Yeni proforma" else "Yeni çalışma dökümü", Icons.Default.Description)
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
                if (existingRecords.size > 1) FinanceNotice("Bu dönem ve tutar için birden fazla kayıt var. Belge listesi ve test arşivini kontrol edin.", true)
                if(existing?.testArchived==true) FinanceNotice("Bu belgenin kayıtlı kopyası test arşivinde. Yeniden oluşturmak yerine arşivden geri getirin.",true)
                if (availableProjects.isEmpty()) Text("Seçilen hafta ve müşteri için çalışma kaydı yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AdmAction(if (creating) "PDF hazırlanıyor…" else if (existing != null && originalProformaPdf(ctx, existing) != null) (if (needsApproval) "Kayıtlı proformayı aç" else "Kayıtlı dökümü aç") else (if (needsApproval) "Proforma oluştur" else "Çalışma dökümü oluştur"), { makeProforma() }, Modifier.fillMaxWidth(), Icons.Default.PictureAsPdf, enabled = canCreate)
            }
            if (BestellingMailMatching.tracked(state).isNotEmpty()) AdmCard { BestellingInboxPanel(state,enabled=!creating) }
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
            if (pdf != null) AdmAction("PDF işlemleri", { detail = null; activePdf = pdf }, Modifier.fillMaxWidth(), Icons.Default.PictureAsPdf)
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
            AdmAction("Kapat", { detail = null }, Modifier.fillMaxWidth(), primary = false)
        }
    }
    activePdf?.let { file -> PdfActionDialog(file) { activePdf = null } }
}

private fun cachedProformaPdf(ctx: Context, id: String): File {
    val safeId = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
    return File(File(ctx.filesDir, "proforma_pdfs"), "Proforma_${safeId}.pdf")
}

// PDF ÇIKTISI (Aynı)
fun createProformaPdfFile(
    ctx: Context, state: AppState, projectFullName: String, year: Int, week: Int,
    totalHours: Double, rate: Double, totalLabor: Double, totalExpenses: Double,
    subtotal: Double, btwRate: Double, btwAmount: Double, grandTotal: Double,
    note: String = ""
): File {
    val doc = PdfDocument()
    val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
    val page = doc.startPage(pageInfo)
    val canvas = page.canvas
    val fontRegular = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    val fontBold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    val paintText = Paint().apply { isAntiAlias = true; color = android.graphics.Color.BLACK; textSize = 9f; typeface = fontRegular }
    val paintBold = Paint().apply { isAntiAlias = true; color = android.graphics.Color.BLACK; textSize = 9f; typeface = fontBold }
    val paintLine = Paint().apply { isAntiAlias = true; color = android.graphics.Color.BLACK; strokeWidth = 0.8f }
    var y = 70f
    val leftMargin = 50f
    val rightMargin = 545f
    val rightColX = 320f
    val priceColX = 470f 
    val rightAlignX = 540f
    val proj = resolveProject(state, projectFullName)
    val customer = customerForProject(state, projectFullName)

    var leftY = y
    if (customer != null) {
        canvas.drawText(customer.name, leftMargin, leftY, paintBold); leftY += 14f
        canvas.drawText(listOf(listOf(customer.street, customer.houseNumber).filter { it.isNotBlank() }.joinToString(" "), listOf(customer.zipCode, customer.city).filter { it.isNotBlank() }.joinToString(" "), customer.country).filter { it.isNotBlank() }.joinToString(", "), leftMargin, leftY, paintText); leftY += 14f
        if (customer.btw.isNotBlank()) canvas.drawText("BTW: ${customer.btw}", leftMargin, leftY, paintText)
    } else {
        canvas.drawText("Müşteri Bilgisi Yok", leftMargin, leftY, paintBold)
    }

    var rightY = y
    canvas.drawText(state.compName, rightColX, rightY, paintBold); rightY += 14f
    canvas.drawText(listOf(listOf(state.compStreet, state.compHouseNumber).filter { it.isNotBlank() }.joinToString(" "), listOf(state.compZipCode, state.compCity).filter { it.isNotBlank() }.joinToString(" "), state.compCountry).filter { it.isNotBlank() }.joinToString(", "), rightColX, rightY, paintText); rightY += 14f
    canvas.drawText("BTW: ${state.compBtw}", rightColX, rightY, paintText); rightY += 14f
    if (state.compGsm.isNotBlank()) canvas.drawText("GSM: ${state.compGsm}", rightColX, rightY, paintText)

    y = 190f
    val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
    canvas.drawText(dateStr, leftMargin, y, paintText)
    y += 30f
    canvas.drawText("$projectFullName", leftMargin, y, paintBold)
    y += 15f
    canvas.drawText("Week $week", leftMargin, y, paintText)
    if (note.isNotBlank()) {
        // Default output remains identical; optional notes are wrapped before the hours section.
        y += 18f
        var line = ""
        for (character in note.trim().replace(Regex("\\s+"), " ").take(140)) {
            if (character == '\n' || paintText.measureText(line + character) > rightMargin - leftMargin) {
                canvas.drawText(line, leftMargin, y, paintText)
                y += 12f
                line = ""
            }
            if (character != '\n') line += character
        }
        if (line.isNotEmpty()) { canvas.drawText(line, leftMargin, y, paintText); y += 12f }
    }
    y += 50f
    canvas.drawText("Gepresteerde uren", leftMargin, y, paintBold)
    y += 15f
    val hoursText = "${fmt(totalHours)} uur à €${"%.2f".format(rate).replace('.', ',')}"
    canvas.drawText(hoursText, leftMargin, y, paintText)
    canvas.drawText("€", priceColX, y, paintText)
    val laborStr = "%.2f".format(totalLabor).replace('.', ',')
    canvas.drawText(laborStr, rightAlignX - paintText.measureText(laborStr), y, paintText)
    y += 25f
    canvas.drawText("Kosten", leftMargin, y, paintBold)
    canvas.drawText("€", priceColX, y, paintText)
    val expStr = "%.2f".format(totalExpenses).replace('.', ',')
    canvas.drawText(expStr, rightAlignX - paintText.measureText(expStr), y, paintText)
    y += 40f
    canvas.drawLine(priceColX, y, rightMargin, y, paintLine)
    y += 20f
    canvas.drawText("Subtotaal", leftMargin, y, paintBold)
    canvas.drawText("€", priceColX, y, paintText)
    val subStr = "%.2f".format(subtotal).replace('.', ',')
    canvas.drawText(subStr, rightAlignX - paintText.measureText(subStr), y, paintText)
    y += 20f
    if (btwRate == 0.0) {
        canvas.drawText("BTW verlegd 0 %", leftMargin, y, paintBold)
        canvas.drawText("€", priceColX, y, paintText)
        canvas.drawText("-", rightAlignX - paintText.measureText("-"), y, paintText)
    } else {
        canvas.drawText("BTW ${btwRate.toInt()} %", leftMargin, y, paintBold)
        canvas.drawText("€", priceColX, y, paintText)
        val btwStr = "%.2f".format(btwAmount).replace('.', ',')
        canvas.drawText(btwStr, rightAlignX - paintText.measureText(btwStr), y, paintText)
    }
    y += 25f
    canvas.drawLine(priceColX, y, rightMargin, y, paintLine)
    y += 25f
    canvas.drawText("Totaal", leftMargin, y, paintBold)
    canvas.drawText("€", priceColX, y, paintBold)
    val totalStr = "%.2f".format(grandTotal).replace('.', ',')
    canvas.drawText(totalStr, rightAlignX - paintBold.measureText(totalStr), y, paintBold)
    y += 80f
    val notes = listOf(
        "Manurenlijst toevoegen als PDF toevoegen in mail",
        "Eventuele bonnen van parkeerkosten toevoegen in mail",
        "Factuur Hotelovernachtingen toevoegen in mail",
        "Eventuele werkbon indien deze is verstrekt door FVDL (betreft geen urenstaat of weekstaat)",
        "Materialen middels een apart PDF af leveren."
    )
    notes.forEach { note ->
        canvas.drawText(note, leftMargin, y, paintText)
        y += 15f
    }
    doc.finishPage(page)
    val safeName = projectFullName.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(90)
    val file = File(ctx.filesDir, "Proforma_${safeName}_${year}_W$week.pdf")
    try {
        DataFiles.write(ctx, file.name) { output -> doc.writeTo(output) }
    } finally { doc.close() }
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
