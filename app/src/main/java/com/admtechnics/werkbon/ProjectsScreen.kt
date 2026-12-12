package com.admtechnics.werkbon

import android.widget.Toast
import android.content.Context
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.IsoFields
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

@Composable
internal fun ProjectsScreen(state: AppState, onEditWork: ((ReportWork) -> Unit)? = null, onChange: (AppState) -> Unit) {
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var newName by rememberSaveable { mutableStateOf("") }
    var newCode by rememberSaveable { mutableStateOf("") }
    var newCity by rememberSaveable { mutableStateOf("") }
    var selectedCustomer by rememberSaveable { mutableStateOf("") }
    var selectedIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedEdit by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val customerNames = state.customers.filterNot{it.archived}.map{it.name}.distinct()
    val workRevision by WeekStore.changes.collectAsState()
    val weeks = remember(workRevision) { WeekStore.load(ctx) }
    val activityRevision by ProjectActivity.changes.collectAsState()
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val expenses = remember(expenseRevision) { ExpenseStore.load(ctx) }
    val activityResult=remember(activityRevision){runCatching{ProjectActivity.load(ctx)}}
    val activity=activityResult.getOrDefault(emptyMap())

    AdmScreen {
        AdmCard {
            AdmSection("Yeni proje ekle", Icons.Default.Add)
            AdmField("", newName, { newName = it; error = "" }, icon = Icons.Default.WorkOutline, placeholder = "Proje / müşteri adı")
            AdmField("", newCode, { newCode = it; error = "" }, icon = Icons.Default.Tag, placeholder = "Proje kodu (örn. E260320)")
            AdmField("", newCity, { newCity = it }, icon = Icons.Default.LocationOn, placeholder = "Proje şehri (örn. Groningen)")
            Picker("Firma / müşteri", selectedCustomer.ifBlank { "Müşteri seçin" }, customerNames,
                { selectedCustomer = it }, Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            AdmAction("Projeyi kaydet", {
                val name = newName.trim(); val code = newCode.trim()
                if (state.projectsForCode(code).isNotEmpty()) error = "Bu proje kodu güncel veya geçmiş bir projeye bağlı."
                else {
                    onChange(state.copy(projects = state.projects + Project(code, name, selectedCustomer, newCity.trim(),createdAt=System.currentTimeMillis())))
                    newName = ""; newCode = ""; newCity = ""; selectedCustomer = ""; error = ""
                }
            }, icon = Icons.Default.Check, enabled = newName.isNotBlank() && newCode.isNotBlank() && newCity.isNotBlank() && selectedCustomer in customerNames)
        }
        AdmSection("Mevcut projeler", Icons.Default.FolderOpen)
        AdmField("", query, { query = it }, icon = Icons.Default.Search, placeholder = "Şehir, proje veya müşteri ara…")
        Text("Son kullanılan veya yeni eklenen projeler en üstte.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(activityResult.isFailure)FinanceNotice("Proje sıralama bilgisi okunamadı; kayıtlı çalışma tarihleri kullanılıyor.",true)
        val ranked=ProjectActivity.ranked(state,activity,reportWork(weeks),reportExpenses(expenses))
        val filtered=ranked.filter{"${it.code} ${it.name} ${it.city} ${it.customerName}".contains(query,true)}
        val active=filtered.filterNot{it.archived}
        val archived=filtered.filter{it.archived}
        @Composable fun Rows(items:List<Project>){
            AdmCard(padding=0.dp){
                items.forEachIndexed{index,p->
                    val subtitle=listOf(p.city,p.customerName.ifBlank{"Firma seçilmedi"}).filter{it.isNotBlank()}.joinToString(" · ")
                    AdmListRow(p.code+" · "+p.name,subtitle,Icons.Default.FolderOpen,
                        onClick={selectedEdit=false;selectedIndex=state.projects.indexOf(p)},
                        trailing={IconButton(onClick={selectedEdit=true;selectedIndex=state.projects.indexOf(p)}){
                            Icon(Icons.Default.Edit,contentDescription="Projeyi düzenle · "+p.code)
                        }})
                    if(index<items.lastIndex)AdmDivider()
                }
            }
        }
        if(active.isEmpty())AdmEmpty("Proje bulunamadı","Yeni proje ekleyin veya aramayı değiştirin.",Icons.Default.FolderOpen)
        else Rows(active)
        if(archived.isNotEmpty()){
            AdmSection("Arşivlenen projeler",Icons.Default.Inventory2)
            Rows(archived)
        }

    }

    selectedIndex?.let { index ->
        state.projects.getOrNull(index)?.let { project ->
            ProjectDetails(project, state, weeks, expenses, { selectedIndex = null }, { updated ->
                onChange(state.copy(projects = state.projects.toMutableList().also { it[index] = updated })); selectedIndex = null
            }, {
                onChange(state.copy(projects = state.projects.toMutableList().also { it.removeAt(index) })); selectedIndex = null
            }, onExportProforma = { id ->
                onChange(state.copy(proformas = state.proformas.map { if (it.id == id) it.copy(exported = true) else it }))
            },initialEdit=selectedEdit,onEditWork=onEditWork)
        }
    }
}

@Composable
private fun ProjectDetails(
    project: Project, state: AppState, weeks: Map<String, List<WorkEntry>>, expenses: Map<String, List<Expense>>,
    onDismiss: () -> Unit, onSave: (Project) -> Unit, onDelete: () -> Unit, onExportProforma: (String) -> Unit,
    initialEdit:Boolean=false,onEditWork:((ReportWork)->Unit)?=null
) {
    val ctx = LocalContext.current
    var edit by rememberSaveable(project) { mutableStateOf(initialEdit) }
    var confirmArchive by remember{mutableStateOf(false)}
    var name by rememberSaveable(project) { mutableStateOf(project.name) }
    var code by rememberSaveable(project) { mutableStateOf(project.code) }
    var city by rememberSaveable(project) { mutableStateOf(project.city) }
    var customer by rememberSaveable(project) { mutableStateOf(project.customerName) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var history by rememberSaveable { mutableStateOf("") }
    var historyWorker by rememberSaveable(project) { mutableStateOf<String?>(null) }
    var historyWork by remember(project) { mutableStateOf<ReportWork?>(null) }
    var invoiceDetail by remember { mutableStateOf<SentInvoice?>(null) }
    var proformaDetail by remember { mutableStateOf<Proforma?>(null) }
    var activePdf by remember { mutableStateOf<File?>(null) }
    var legacyPdfName by remember { mutableStateOf<String?>(null) }
    var pdfOwner by remember { mutableStateOf("") }
    var documentRevision by remember { mutableStateOf(0) }
    var chooseWerkbon by rememberSaveable { mutableStateOf(false) }
    val historyScope=rememberCoroutineScope()
    var historyPdfBusy by remember { mutableStateOf(false) }
    val fullName = "${project.code} - ${project.name}"
    val uniqueLabel = state.projects.count { "${it.code} - ${it.name}" == fullName } == 1
    fun belongs(label: String) = resolveProject(state,label)==project
    fun referencesCode(label: String) = project.identities().any{it.code.trim().equals(label.substringBefore(" - ").trim(),true)}
    val allWork = reportWork(weeks)
    val work = allWork.filter { belongs(it.entry.project) }
    val costs = reportExpenses(expenses).filter { belongs(it.expense.project) }
    val proformas = state.visibleProformas.filter { belongs(it.projectName) }
    val invoices = state.visibleInvoices.filter { belongs(it.projectName) || (resolveProject(state,it.projectName)==null&&state.projectsForCode(it.workProjectCode).singleOrNull()==project) }
    val allDocuments = remember(documentRevision) { DocumentStore.load(ctx) }
    val documents = allDocuments.filter { belongs(it.projectLabel) || (resolveProject(state,it.projectLabel)==null&&state.projectsForCode(it.projectCode).singleOrNull()==project) }
    val werkbonDocuments = documents.filter { it.type == DocumentType.WERKBON }.sortedByDescending { it.createdAt }
    val legacyDocuments = remember(documentRevision, project, weeks, expenses) {
        val knownLabels = (state.projects.map { "${it.code} - ${it.name}" } + weeks.values.flatten().map { it.project } + expenses.values.flatten().map { it.project }).distinct()
        existingLegacyWerkbonPdfs(ctx, knownLabels, ::belongs, werkbonDocuments)
    }
    val otherDocuments = visibleProjectDocuments(state,documents).filter { it.type != DocumentType.WERKBON }.sortedByDescending { it.createdAt }
    val codeUsed = weeks.values.flatten().any { referencesCode(it.project) } || expenses.values.flatten().any { referencesCode(it.project) } ||
        state.proformas.any { referencesCode(it.projectName) } || state.sentInvoices.any { referencesCode(it.projectName) || referencesCode(it.workProjectCode) } ||
        allDocuments.any { referencesCode(it.projectLabel) || referencesCode(it.projectCode) } || project.identities().any{legacyWerkbonReferencesCode(ctx,it.code)}
    val contributionRows = contributionWork(state, work)
    val wages = datedWorkforceCosts(state, contributionRows)
    val contribution = contributionRevenue(state, contributionRows)
    val contributionMissing = reportMissing(state, contributionRows)
    val salaryShares = projectFixedSalaryShares(state,allWork,work)
    val ownerSalary = salaryShares.values.sum()
    val complete = uniqueLabel&&contributionMissing.isEmpty()&&wages.missingWorkers.isEmpty()
    val missingRevenue = reportMissing(state, work)
    val labor = reportAmount(state, work)
    val expenseTotal = r2(costs.sumOf { it.expense.amount })
    val formatter = DateTimeFormatter.ofPattern("dd MMM yyyy", java.util.Locale("tr", "TR"))

    fun openDocument(document: GeneratedDocument) {
        val file = DocumentStore.file(ctx, document)
        if (file != null) { history = ""; pdfOwner = document.recordId; activePdf = file }
        else Toast.makeText(ctx, "Bu kaydın orijinal PDF dosyası bulunamadı veya doğrulanamadı. Yedekten geri yükleyebilirsiniz.", Toast.LENGTH_LONG).show()
    }

    val subtitle = if (edit) project.code else listOf(project.code, project.customerName).filter { it.isNotBlank() }.joinToString(" · ")
    if (historyWorker == null && historyWork == null) AdmSheet(if (edit) "Projeyi düzenle" else project.name, onDismiss, subtitle) {
        if (edit) {
            AdmField("Proje adı", name, { name = it; error = "" }, icon = Icons.Default.WorkOutline)
            AdmField("Proje kodu", code, { code = it; error = "" }, icon = Icons.Default.Tag)
            AdmField("Proje şehri", city, { city = it }, icon = Icons.Default.LocationOn, placeholder = "Örn. Groningen")
            Text("Şehir arama ve alfabetik seçimlerde kullanılır. Projeler listesi son kayıt işlemine göre sıralanır.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Picker("Firma / müşteri", customer.ifBlank { "Müşteri seçin" }, state.customers.filter{!it.archived||it.name==project.customerName}.map{it.name}.distinct(), { customer = it }, Modifier.fillMaxWidth())

            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            AdmAction("Değişiklikleri kaydet", {
                val updated = project.copy(code=code.trim(),name=name.trim(),customerName=customer,city=city.trim())
                runCatching { editProject(state,project,updated) }.onSuccess(onSave)
                    .onFailure { error=it.message?:"Proje değişikliği kaydedilemedi." }
            }, icon = Icons.Default.Check, enabled = name.isNotBlank() && code.isNotBlank())
            AdmAction("Ayrıntılara dön", { edit = false }, icon = Icons.Default.ArrowBack, primary = false)
        } else {
            AdmSummaryBand(expandToContent=true){
                Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("Bu projeden ADM’e kalan",color=MaterialTheme.colorScheme.inverseOnSurface,style=MaterialTheme.typography.bodySmall)
                    Text(if(complete)money(r2(contribution-wages.total-ownerSalary)) else "—",color=MaterialTheme.colorScheme.inversePrimary,style=MaterialTheme.typography.headlineSmall)
                    HorizontalDivider(color=MaterialTheme.colorScheme.inverseOnSurface.copy(alpha=.18f))
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        AdmHeroMetric("Çalışma",hoursText(work.sumOf{it.entry.hours()})+" sa",Modifier.weight(1f))
                        AdmHeroMetric("İşçilik geliri",if(contributionMissing.isEmpty())money(contribution) else "—",Modifier.weight(1f))
                    }
                }
            }
            if(project.archived)FinanceNotice("Arşivde · Yeni çalışma ve fiş seçimlerinde görünmez. Geçmiş kayıtlar korunur.")
            if (!uniqueLabel) FinanceNotice("Aynı kod ve adda birden çok proje var. Geçmiş kayıtlar güvenle ayrılamadığı için otomatik eşleştirilmedi.", true)
            AdmSection("Proje kazancı nasıl hesaplanıyor?",Icons.Default.Calculate)
            AdmCard{
                FinanceAmountRow(if(contributionMissing.isEmpty())"Müşteriden işçilik geliri" else "Bilinen işçilik geliri",contribution)
                Text("Net çalışma saatleri × ilgili yılın müşteri ücreti.",style=MaterialTheme.typography.bodySmall)
                FinanceAmountRow(if(wages.missingWorkers.isEmpty())"Saatlik çalışan / taşeron alacakları" else "Bilinen çalışan alacakları",wages.total)
                Text("Çalışılan tarihte geçerli ücretler. Ödemenin yapıldığını göstermez.",style=MaterialTheme.typography.bodySmall)
                FinanceAmountRow("Firma sahibi maaş payı",ownerSalary)
                Text("Günlük maaş karşılığı aynı gün çalışılan projelere net saha saatleri oranında dağıtılır; iki kez düşülmez.",style=MaterialTheme.typography.bodySmall)
                AdmDivider()
                if(complete)FinanceAmountRow("ADM’e kalan",r2(contribution-wages.total-ownerSalary),strong=true)
                else Text("ADM’e kalan hesaplanamadı.",color=MaterialTheme.colorScheme.error)
            }
            if(!complete)FinanceNotice("Eksik müşteri, çalışan ücreti veya belirsiz proje eşleşmesi var. Bilinen tutarlar kısmi gösterilir.",true)
            AdmCard{
                AdmSection("Fişler ve fatura tahmini",Icons.Default.ReceiptLong)
                FinanceAmountRow("Fiş ve gider toplamı",expenseTotal)
                if(missingRevenue.isEmpty()&&uniqueLabel)FinanceAmountRow("Tahmini fatura · KDV hariç",r2(labor+expenseTotal),strong=true)
                else Text("Tahmini fatura hesaplanamadı.",style=MaterialTheme.typography.bodySmall)
                Text("Fişlerin müşteriye aynı tutarla yansıtıldığı varsayılır. ADM’e kalan, tahmini çalışma kazancıdır; tahsilat veya muhasebesel net kâr değildir.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AdmSection("Çalışanlar", Icons.Default.Groups)
            if (wages.lines.isEmpty()) AdmEmpty("Kayıt yok", "Bu projede çalışma bulunamadı.", Icons.Default.Groups)
            else AdmCard(padding = 0.dp) {
                val byWorker = contributionRows.groupBy { it.entry.worker }
                wages.lines.sortedBy { it.name }.forEachIndexed { index, worker ->
                    val rows = byWorker.getValue(worker.name)
                    val salary=salaryShares[worker.name]?:0.0
                    val pay=worker.amount?.let{it+salary}
                    val revenue=contributionRevenue(state,rows).takeIf{reportMissing(state,rows).isEmpty()}
                    AdmListRow(worker.name, "${hoursText(worker.hours)} sa · İşçilik geliri: ${revenue?.let(::money)?:"—"}", Icons.Default.PersonOutline,
                        trailing = { Column(horizontalAlignment=Alignment.End){
                            Text(pay?.let(::money)?:"—",fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
                            Text(if(salary>0)"Maaş payı dahil" else "Çalışan alacağı",style=MaterialTheme.typography.labelSmall)
                        } },
                        onClick = { historyWorker = worker.name })
                    if (index < wages.lines.lastIndex) AdmDivider()
                }
            }

            AdmSection("Belgeler ve faturalar", Icons.Default.FolderOpen)
            AdmCard(padding = 0.dp) {
                AdmListRow("Faturalar", "${invoices.size} Billit aktarım kaydı", Icons.Default.ReceiptLong, onClick = { history = "invoices" })
                AdmDivider()
                AdmListRow("Proformalar ve çalışma dökümleri", "${proformas.size} kayıt · ${otherDocuments.size} arşivlenmiş PDF", Icons.Default.Description, onClick = { history = "proformas" })
                AdmDivider()
                AdmListRow("Werkbon PDF arşivi", "${werkbonDocuments.size + legacyDocuments.size} kayıtlı PDF", Icons.Default.PictureAsPdf, onClick = { history = "werkbon" })
            }
            AdmListRow(project.city.ifBlank { "Proje şehri girilmedi" }, "Proje şehri", Icons.Default.LocationOn)
            AdmAction("Projeyi düzenle", { edit = true }, icon = Icons.Default.Edit)
            AdmAction(if(project.archived)"Projeyi yeniden etkinleştir" else "Projeyi arşivle",{confirmArchive=true},icon=Icons.Default.Inventory2,primary=false)
            if (codeUsed) Text("Bu projeye bağlı geçmiş kayıtlar var. Arşivleme ile yeni seçimlerden kalkar; geçmiş saatler, fişler ve belgeler korunur.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth(), enabled = !codeUsed) {
                val tint = if (codeUsed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp), tint = tint)
                Spacer(Modifier.width(6.dp)); Text("Projeyi sil", color = tint)
            }
            AdmSection("Haftalık çalışma ve fiş geçmişi",Icons.Default.Schedule)
            ProjectWeeklyHistory(work,costs,formatter){historyWork=it}
        }
    }

    historyWorker?.takeIf { historyWork == null }?.let { name ->
        val rows = work.filter { it.entry.worker == name }
        AdmSheet(name, { historyWorker = null }, fullName) {
            AdmStat("Toplam çalışma", "${hoursText(rows.sumOf { it.entry.hours() })} sa", Icons.Default.Schedule)
            GroupedWorkDays(rows, projectHistory = true) { historyWork = it }
        }
    }
    historyWork?.let { row ->
        val entry = row.entry
        val record = listOf(row)
        val revenue = if (reportMissing(state, record).isEmpty()) money(reportAmount(state, record)) else "—"
        val pay = datedWorkforceCosts(state, record).lines.singleOrNull()?.amount?.let(::money) ?: "—"
        AdmSheet("Çalışma geçmişi", { historyWork = null }, "${row.date.format(formatter)} · ${entry.worker}") {
            AdmCard {
                listOf("Proje" to entry.project, "Başlangıç" to hm(entry.start), "Mola" to hm(entry.pause),
                    "Bitiş" to hm(entry.end), "Net çalışma" to "${hoursText(entry.hours())} sa",
                    "İşçilik cirosu" to revenue, "Çalışan alacağı" to pay).forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, Modifier.weight(1.6f), style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
            if(onEditWork!=null)AdmAction("Werkbon’da düzenle / sil",{onEditWork(row)},icon=Icons.Default.Edit)

        }
    }

    if (history.isNotBlank()) AdmSheet(when (history) { "invoices" -> "Proje faturaları"; "proformas" -> "Proje belgeleri"; else -> "Werkbon PDF arşivi" }, { history = "" }, fullName) {
        when (history) {
            "invoices" -> {
                if (invoices.isEmpty()) AdmEmpty("Fatura kaydı yok", "Bu projeden Billit’e aktarılan faturalar burada görünür.", Icons.Default.ReceiptLong)
                else AdmCard(padding = 0.dp) {
                    invoices.asReversed().forEachIndexed { index, invoice ->
                        AdmListRow(invoice.invoiceNumber, invoice.date, Icons.Default.ReceiptLong,
                            trailing = { FinanceTrailing(invoice.amount) }, onClick = { invoiceDetail = invoice; history = "" })
                        if (index < invoices.lastIndex) AdmDivider()
                    }
                }
                Text("Billit aktarım kaydı, faturanın müşteriye gönderildiği veya ödendiği anlamına gelmez.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            "proformas" -> {
                if (proformas.isEmpty() && otherDocuments.isEmpty()) AdmEmpty("Belge kaydı yok", "Bu projeye ait proformalar ve çalışma dökümleri burada görünür.", Icons.Default.Description)
                if (proformas.isNotEmpty()) AdmCard(padding = 0.dp) {
                    proformas.asReversed().forEachIndexed { index, record ->
                        AdmListRow("${proformaDocumentLabel(state, record)} · ${record.year} / H${record.week}", "${record.date} · ${proformaStatusLabel(state, record)}", Icons.Default.Description,
                            trailing = { FinanceTrailing(record.subtotal) }, onClick = { proformaDetail = record; history = "" })
                        if (index < proformas.lastIndex) AdmDivider()
                    }
                }
                if (otherDocuments.isNotEmpty()) {
                    AdmSection("Oluşturulan PDF sürümleri", Icons.Default.PictureAsPdf)
                    AdmCard(padding = 0.dp) {
                        otherDocuments.forEachIndexed { index, document ->
                            DocumentHistoryRow(document) { openDocument(document) }
                            if (index < otherDocuments.lastIndex) AdmDivider()
                        }
                    }
                }
            }
            else -> {
                if (werkbonDocuments.isEmpty() && legacyDocuments.isEmpty()) AdmEmpty("Arşivlenmiş Werkbon yok", "Yeni oluşturduğunuz Werkbon PDF’leri burada saklanır.", Icons.Default.PictureAsPdf)
                if (werkbonDocuments.isNotEmpty()) AdmCard(padding = 0.dp) {
                    werkbonDocuments.forEachIndexed { index, document ->
                        DocumentHistoryRow(document) { openDocument(document) }
                        if (index < werkbonDocuments.lastIndex) AdmDivider()
                    }
                }
                if (legacyDocuments.isNotEmpty()) {
                    AdmSection("Eski sürümde kayıtlı PDF’ler", Icons.Default.History)
                    AdmCard(padding = 0.dp) {
                        legacyDocuments.forEachIndexed { index, legacy ->
                            AdmListRow("Werkbon · ${legacy.year} / Hafta ${legacy.week}", "Eski sürümde kayıtlı PDF", Icons.Default.PictureAsPdf, onClick = {
                                if (legacy.file.isFile) {
                                    val code = legacy.projectLabel.substringBefore(" - ", project.code)
                                    val name = legacy.projectLabel.substringAfter(" - ", project.name)
                                    legacyPdfName = pdfExportFilename("Werkbon", code, name, legacy.week)
                                    history = ""; activePdf = legacy.file
                                }
                                else Toast.makeText(ctx, "Bu PDF dosyası artık bulunamıyor.", Toast.LENGTH_LONG).show()
                            })
                            if (index < legacyDocuments.lastIndex) AdmDivider()
                        }
                    }
                }
                Text("Yeni arşiv kayıtları PDF’nin oluşturulduğunu gösterir. Eski dosyalar yalnızca gerçekten saklanmışsa listelenir; oluşturulma tarihi tahmin edilmez. Yazdırma veya müşteriye teslim bilgisi tutulmaz. Saklanmamış PDF’ler geçmiş haftanın kayıtlarından yeniden oluşturulabilir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AdmAction("Geçmiş haftadan PDF oluştur", { history = ""; chooseWerkbon = true }, icon = Icons.Default.Add, enabled = work.isNotEmpty() || costs.isNotEmpty())
            }
        }
    }
    invoiceDetail?.let { invoice ->
        AdmSheet("Fatura aktarım kaydı", { invoiceDetail = null }, invoice.invoiceNumber) {
            FinanceStatus("Billit’e aktarıldı", completed = true)
            Text(invoice.customerName, style = MaterialTheme.typography.titleMedium)
            Text(invoice.projectName, style = MaterialTheme.typography.bodyMedium)
            Text(invoice.date, style = MaterialTheme.typography.bodySmall)
            if (invoice.reference.isNotBlank()) FinanceNotice("Referans: ${invoice.reference}")
            if (invoice.workYear > 0) Text("${invoice.workYear} · Hafta ${invoice.workWeek}", style = MaterialTheme.typography.bodyMedium)
            FinanceAmountRow("Aktarılan fatura toplamı", invoice.amount, strong = true)
            FinanceNotice("Faturanın PDF’si ve gönderim/ödeme durumu Billit’ten takip edilir.")
        }
    }
    proformaDetail?.let { record ->
        val original = originalProformaPdf(ctx, record)
        AdmSheet(proformaDocumentLabel(state, record), { proformaDetail = null }, "${record.year} · Hafta ${record.week}") {
            FinanceStatus(proformaStatusLabel(state, record), record.invoiceNumber.isNotBlank())
            Text(record.projectName, style = MaterialTheme.typography.titleMedium)
            Text(record.date, style = MaterialTheme.typography.bodySmall)
            record.items.forEach { item -> FinanceAmountRow(item.description, r2(item.quantity * item.price)) }
            FinanceAmountRow("Kaydedilen ara toplam", record.subtotal, strong = true)
            if (record.note.isNotBlank()) Text(record.note)
            if (record.reference.isNotBlank()) FinanceNotice("Referans: ${record.reference}")
            if (record.invoiceNumber.isNotBlank()) FinanceNotice("Fatura: ${record.invoiceNumber}")
            if (original != null) AdmAction("Orijinal PDF’yi aç", { proformaDetail = null; pdfOwner = record.id; activePdf = original }, icon = Icons.Default.PictureAsPdf)
            else FinanceNotice("Bu eski kaydın orijinal PDF dosyası bulunamadı. Yeni PDF oluşturmak için Proforma ekranında ilgili dönemi seçebilirsiniz.")
        }
    }
    if (chooseWerkbon) AdmSheet("Werkbon haftası", { if (!historyPdfBusy) chooseWerkbon = false }, "Seçilen haftanın güncel kayıtlarından yeni PDF oluşturulur") {
        if(historyPdfBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val choices = (work.map { Triple(it.year, it.week, it.entry.project) } + costs.map { row -> Triple(row.date.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR), row.date.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR), row.expense.project) })
            .distinct().sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }.thenByDescending { it.second }.thenBy { it.third })
        AdmCard(padding = 0.dp) {
            choices.forEachIndexed { index, (year, week, label) ->
                AdmListRow("$year · Hafta $week", label, Icons.Default.CalendarToday, onClick = {
                    if (!historyPdfBusy) {
                        historyPdfBusy = true
                        historyScope.launch {
                            try {
                                val (file,warning)=WerkbonDocumentGeneration.create(ctx,label,year,week,project.code)
                                activePdf=file
                                documentRevision++; chooseWerkbon=false
                                if(warning!=null)Toast.makeText(ctx,warning,Toast.LENGTH_LONG).show()
                            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
                            catch(e:Exception) {
                                Toast.makeText(ctx,"PDF oluşturulamadı veya arşivlenemedi: ${e.message}",Toast.LENGTH_LONG).show()
                            } finally { historyPdfBusy=false }
                        }
                    }
                })
                if (index < choices.lastIndex) AdmDivider()
            }
        }
    }
    activePdf?.let { file ->
        PdfActionDialog(file, onExport = { if (pdfOwner.isNotBlank()) onExportProforma(pdfOwner) }, preferredName = legacyPdfName) {
            activePdf = null; pdfOwner = ""; legacyPdfName = null
        }
    }
    if(confirmArchive)AdmConfirm(if(project.archived)"Projeyi etkinleştir" else "Projeyi arşivle",if(project.archived)"Proje yeniden yeni çalışma seçimlerinde görünecek." else "Yeni çalışma ve fiş seçimlerinden kalkar. Portal eşitlendiğinde yeni kayıt girişi de kapanır. Geçmiş kayıtlar silinmez.",if(project.archived)"Etkinleştir" else "Arşivle",{confirmArchive=false;onSave(project.copy(archived=!project.archived))},{confirmArchive=false},destructive=!project.archived)
    if (confirmDelete && !codeUsed) AdmConfirm("Proje silinsin mi?", "${project.code} · ${project.name} proje listesinden kaldırılacak. Bu projeye bağlı geçmiş kayıt bulunmuyor.", "Projeyi sil", { confirmDelete = false; onDelete() }, { confirmDelete = false }, destructive = true)
}


internal data class ProjectHistoryWeek(val year:Int,val week:Int,val work:List<ReportWork>,val expenses:List<ReportExpense>)
internal fun projectHistoryWeeks(work:List<ReportWork>,expenses:List<ReportExpense>):List<ProjectHistoryWeek>{
    val w=work.groupBy{it.year to it.week}
    val e=expenses.groupBy{it.date.get(IsoFields.WEEK_BASED_YEAR) to it.date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}
    return (w.keys+e.keys).distinct().sortedWith(compareByDescending<Pair<Int,Int>>{it.first}.thenByDescending{it.second})
        .map{(y,n)->ProjectHistoryWeek(y,n,w[y to n].orEmpty(),e[y to n].orEmpty())}
}

@Composable
private fun ProjectWeeklyHistory(work:List<ReportWork>,costs:List<ReportExpense>,formatter:DateTimeFormatter,onWork:(ReportWork)->Unit){
    val ctx=LocalContext.current
    val groups=projectHistoryWeeks(work,costs)
    var expanded by rememberSaveable{mutableStateOf("")}
    if(groups.isEmpty())AdmEmpty("Geçmiş kayıt yok","Çalışmalar ve fişler burada haftalık görünür.",Icons.Default.History)
    for(group in groups){
        val id="${group.year}-W${group.week}"
        val isOpen=expanded==id
        AdmCard(padding=0.dp){
            AdmListRow("${group.year} · Hafta ${group.week}",
                "${hoursText(group.work.sumOf{it.entry.hours()})} sa · ${group.expenses.size} fiş · ${money(group.expenses.sumOf{it.expense.amount})}",
                Icons.Default.CalendarToday,trailing={Icon(if(isOpen)Icons.Default.ExpandLess else Icons.Default.ExpandMore,null)},
                onClick={expanded=if(isOpen)"" else id})
        }
        if(isOpen){
            if(group.work.isEmpty())Text("Bu haftada çalışma kaydı yok.",style=MaterialTheme.typography.bodySmall)
            else GroupedWorkDays(group.work,projectHistory=true){onWork(it)}
            AdmSection("Haftanın fişleri",Icons.Default.ReceiptLong)
            if(group.expenses.isEmpty())Text("Bu haftada fiş yok.",style=MaterialTheme.typography.bodySmall)
            else AdmCard(padding=0.dp){
                group.expenses.sortedByDescending{it.date}.forEachIndexed{index,row->
                    if(index>0)AdmDivider()
                    AdmListRow(row.expense.category,row.date.format(formatter),Icons.Default.ReceiptLong,trailing={
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            if(row.expense.image.isNotBlank())Thumb(File(receiptsDir(ctx),row.expense.image))
                            Text(money(row.expense.amount),fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
                        }
                    })
                }
            }
        }
    }
}

@Composable
private fun DocumentHistoryRow(document: GeneratedDocument, onClick: () -> Unit) {
    val date = runCatching { LocalDateTime.parse(document.createdAt).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")) }.getOrDefault(document.createdAt)
    AdmListRow("${documentTypeLabel(document.type)} · ${document.year} / Hafta ${document.week}", "$date · PDF oluşturuldu", Icons.Default.PictureAsPdf, onClick = onClick)
}


internal data class LegacyWerkbonPdf(val year: Int, val week: Int, val file: File, val projectLabel: String)

/** Read actual old files only; filenames establish the work period, never creation or delivery. */
internal fun existingLegacyWerkbonPdfs(
    ctx: Context, knownLabels: List<String>, belongs: (String) -> Boolean, archived: List<GeneratedDocument>
): List<LegacyWerkbonPdf> = DataFiles.withLock {
    val directory = File(ctx.filesDir, "pdfs").canonicalFile
    if (!directory.isDirectory) return@withLock emptyList()
    fun oldFilenameLabel(label: String) = label.replace(" ", "_").replace("(", "").replace(")", "")
    val labelsByFilename = knownLabels.groupBy(::oldFilenameLabel)
    val pattern = Regex("^Werkbon_W(\\d{1,2})(\\d{4})_(.+)\\.pdf$")
    directory.listFiles().orEmpty().mapNotNull { file ->
        val match = pattern.matchEntire(file.name) ?: return@mapNotNull null
        if (!file.isFile || file.canonicalFile.parentFile != directory) return@mapNotNull null
        val week = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
        val year = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
        if (year !in 1900..9999 || week !in 1..LocalDate.of(year, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)) return@mapNotNull null
        val matches = labelsByFilename[match.groupValues[3]].orEmpty()
        if (matches.isEmpty() || matches.any { !belongs(it) }) return@mapNotNull null
        val valid = runCatching { file.inputStream().use { input ->
            val header = ByteArray(5)
            input.read(header) == 5 && header.contentEquals("%PDF-".toByteArray(Charsets.US_ASCII))
        } }.getOrDefault(false)
        if (!valid) return@mapNotNull null
        val samePeriod = archived.filter { it.year == year && it.week == week && it.sha256.isNotBlank() }
        if (samePeriod.isNotEmpty()) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (samePeriod.any { it.sha256 == hash && DocumentStore.file(ctx, it) != null }) return@mapNotNull null
        }
        LegacyWerkbonPdf(year, week, file.canonicalFile, matches.first())
    }.sortedWith(compareByDescending<LegacyWerkbonPdf> { it.year }.thenByDescending { it.week }.thenBy { it.file.name })
}


private fun legacyWerkbonReferencesCode(ctx: Context, code: String): Boolean = DataFiles.withLock {
    val directory = File(ctx.filesDir, "pdfs").canonicalFile
    val cleanCode = code.replace(" ", "_").replace("(", "").replace(")", "")
    if (cleanCode.isBlank()) return@withLock false
    val pattern = Regex("^Werkbon_W\\d{5,6}_${Regex.escape(cleanCode)}_-_.+\\.pdf$")
    directory.listFiles().orEmpty().any { file ->
        file.isFile && file.canonicalFile.parentFile == directory && pattern.matches(file.name) && runCatching {
            file.inputStream().use { input -> val header = ByteArray(5); input.read(header) == 5 && header.contentEquals("%PDF-".toByteArray(Charsets.US_ASCII)) }
        }.getOrDefault(false)
    }
}
