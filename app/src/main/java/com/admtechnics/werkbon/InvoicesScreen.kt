package com.admtechnics.werkbon

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.Locale
import kotlin.math.abs

@Composable
fun InvoicesScreen(state: AppState, onChange: (AppState) -> Unit, title: String,
                   requestOrderPdf: Boolean = false, onOrderPdfHandled: () -> Unit = {}) {
    InvoicesScreenWithInbox(state,onChange,title,rememberBestellingInboxUiPort(),requestOrderPdf,onOrderPdfHandled)
}
@Composable
internal fun InvoicesScreenWithInbox(state: AppState,onChange:(AppState)->Unit,title:String,
    inbox:BestellingInboxUiPort,requestOrderPdf:Boolean=false,onOrderPdfHandled:()->Unit={}) {
    val ctx = LocalContext.current
    var selectedProject by rememberSaveable { mutableStateOf("") }
    var selectedYear by rememberSaveable { mutableStateOf(WeekNav.year) }
    var selectedWeek by rememberSaveable { mutableStateOf(WeekNav.week) }
    var btwRate by rememberSaveable { mutableStateOf(0.0) }
    var reverseCharge by rememberSaveable { mutableStateOf(true) }
    var reference by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    var manualAmount by rememberSaveable { mutableStateOf("") }
    // These primitives survive activity recreation together with the imported reference.
    var orderNumber by rememberSaveable { mutableStateOf("") }
    var orderProject by rememberSaveable { mutableStateOf("") }
    var orderWeek by rememberSaveable { mutableStateOf(0) }
    var orderAmount by rememberSaveable { mutableStateOf(0.0) }
    var orderYear by rememberSaveable { mutableStateOf(0) }
    var mailSourceKey by rememberSaveable { mutableStateOf("") }
    var mailProformaId by rememberSaveable { mutableStateOf("") }
    var mailReviewed by rememberSaveable { mutableStateOf(false) }
    var mailPdfHash by rememberSaveable { mutableStateOf("") }
    val mailSnapshot by inbox.snapshot.collectAsState()
    val order = if (orderNumber.isBlank()) null else Bestelling(orderNumber, orderProject, orderWeek, orderAmount,orderYear.takeIf{it>0})
    var draftId by rememberSaveable { mutableStateOf("") }
    var openedAutoOrigin by rememberSaveable { mutableStateOf("") }
    var autoTaxChosen by rememberSaveable { mutableStateOf(false) }
    var deletingDraft by remember { mutableStateOf<InvoiceDraft?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var confirmRevision by remember { mutableStateOf(-1L) }
    var livePartyId by remember { mutableStateOf("") }
    var liveMode by remember { mutableStateOf(false) }
    var liveNumber by remember { mutableStateOf("") }
    var liveApproved by remember { mutableStateOf(false) }
    var liveSignatureChecked by remember { mutableStateOf(false) }
    var reviewed by remember { mutableStateOf<List<Any?>?>(null) }
    var detailSheet by remember { mutableStateOf(false) }
    var orderSheet by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var messageError by rememberSaveable { mutableStateOf(false) }
    var historyQuery by rememberSaveable { mutableStateOf("") }
    var withdrawing by remember { mutableStateOf(false) }
    var withdrawalError by remember { mutableStateOf("") }
    var historyRecord by remember { mutableStateOf<SentInvoice?>(null) }
    var closedHistory by rememberSaveable { mutableStateOf(false) }
    var invoiceNote by remember(historyRecord){mutableStateOf(historyRecord?.localNote.orEmpty())}
    val hiddenInvoices=state.sentInvoices.filter{it.localHidden&&!it.testArchived}
    var editingInvoice by remember { mutableStateOf<SentInvoice?>(null) }
    var editInvNumber by remember { mutableStateOf("") }
    var editCustomerName by remember { mutableStateOf("") }
    var editProjectName by remember { mutableStateOf("") }
    var editAmount by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val latestState by rememberUpdatedState(state)
    val latestOnChange by rememberUpdatedState(onChange)
    val journalRevision by BillitInvoiceJournal.changes.collectAsState()
    val pendingResult=remember(journalRevision,state){runCatching{BillitInvoiceJournal.read(ctx)}}
    val blockedByBillit=pendingResult.isFailure||pendingResult.getOrNull()!=null
    LaunchedEffect(ctx,state.compBtw){
        livePartyId=withContext(Dispatchers.IO){
            runCatching{BillitLiveCredentials.load(ctx)?.partyId.orEmpty()}.getOrDefault("")
        }
        liveMode=false
        confirm=false
    }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            reading = true
            scope.launch {
                try {
                    val imported = withContext(Dispatchers.IO) { BestellingReader.read(ctx, uri) }
                    val project = latestState.projectsForCode(imported.project).singleOrNull()
                        ?: error("Proje bulunamadı veya birden fazla proje eşleşti.")
                    draftId="";openedAutoOrigin="";autoTaxChosen=false;confirm=false;reviewed=null
                    imported.year?.let{selectedYear=it}
                    selectedWeek = imported.week
                    selectedProject = TeamProjectKeys.label(project)
                    orderNumber = imported.order
                    orderProject = imported.project
                    orderWeek = imported.week
                    orderAmount = imported.amount
                    orderYear=imported.year?:0
                    mailSourceKey="";mailProformaId="";mailReviewed=false;mailPdfHash=""
                    reference = imported.reference
                    description = ""
                    manual = false
                    message = "PDF okundu. Çalışma yılını ve eşleşen tutarı kontrol edin."
                    messageError = false
                    orderSheet = true
                } catch (e: Exception) {
                    message = "PDF okunamadı: ${e.message.orEmpty()}"
                    messageError = true
                } finally { reading = false }
            }
        }
    }
    fun openOrderPdf() {
        runCatching { pdfPicker.launch(arrayOf("application/pdf")) }.onFailure {
            message = "PDF seçici açılamadı."
            messageError = true
        }
    }
    LaunchedEffect(requestOrderPdf) {
        if (requestOrderPdf && !busy && !reading) {
            onOrderPdfHandled()
            openOrderPdf()
        }
    }

    val weekKey = "$selectedYear-W$selectedWeek"
    val workRevision by WeekStore.changes.collectAsState()
    val weekData = remember(workRevision,weekKey) { WeekStore.load(ctx)[weekKey].orEmpty() }
    val availableProjects = weekData.map { WeeklyFinance.projectLabel(state,it.project) }.distinct()
    val selectedProjectInfo = resolveProject(state, selectedProject)
    val customer = customerForProject(state, selectedProject)
    val customerRate = customer?.let { billingRate(it, selectedYear) } ?: 46.61
    val weekEntries = weekData.filter { WeeklyFinance.projectLabel(state,it.project) == selectedProject }
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val expenseSnapshot=remember(expenseRevision,weekKey){ExpenseStore.load(ctx)[weekKey].orEmpty()}
    val weekExpenses = expenseSnapshot.filter { WeeklyFinance.projectLabel(state,it.project) == selectedProject }
    val weeklyPlan=remember(state,selectedYear,selectedWeek,weekData,expenseSnapshot){
        WeeklyFinance.plan(state,selectedYear,selectedWeek,weekData,expenseSnapshot)
    }
    var pendingOrders by remember(state,selectedYear,selectedWeek,weekData,expenseSnapshot,mailSnapshot){
        mutableStateOf(emptyList<PendingBestelling>())
    }
    LaunchedEffect(state,selectedYear,selectedWeek,weekData,expenseSnapshot,mailSnapshot){
        val year=selectedYear
        val week=selectedWeek
        pendingOrders=withContext(Dispatchers.Default){
            val historyPlan=WeeklyFinance.plan(state,year,week,weekData,expenseSnapshot,includeInvoiceHistory=true)
            WeeklyInvoiceDrafts.pendingOrders(state,historyPlan,mailSnapshot)
        }
    }
    val automaticOffers=remember(state,weeklyPlan,mailSnapshot){WeeklyInvoiceDrafts.offers(state,weeklyPlan,mailSnapshot)}
    val activeDraft=state.invoiceDrafts.singleOrNull{it.id==draftId}
    val automaticSelection=openedAutoOrigin.isNotBlank()
    val activeOffer=activeDraft?.let{WeeklyInvoiceDrafts.currentOffer(state,it,automaticOffers)}
    val relatedAuto=state.invoiceDrafts.filter{it.origin!=null&&it.year==selectedYear&&it.week==selectedWeek&&
        selectedProjectInfo!=null&&resolveProject(state,it.project)==selectedProjectInfo}
    fun prepareDrafts(refresh:Boolean=false){
        if(busy||reading||blockedByBillit)return
        try{
            DataFiles.withLock{
                TeamCorrectionSync.requireLocalDraftStable(ctx)
                BillitInvoiceJournal.requireClear(ctx)
                val current=latestState
                if(Store.load(ctx)==current){
                    val freshPlan=WeeklyFinance.plan(current,selectedYear,selectedWeek,
                        WeekStore.load(ctx)[weekKey].orEmpty(),ExpenseStore.load(ctx)[weekKey].orEmpty())
                    val input=if(refresh)current.copy(suppressedInvoiceDrafts=current.suppressedInvoiceDrafts.filterNot{key->freshPlan.sources.any{key in WeeklyFinance.keys(current,it)}}) else current
                    val next=WeeklyInvoiceDrafts.preparePeriod(input,freshPlan,mailSnapshot)
                    if(next!=current)latestOnChange(next)
                }
            }
        }catch(e:Exception){if(refresh){message=e.message.orEmpty();messageError=true}}
    }
    LaunchedEffect(state,weeklyPlan,mailSnapshot,journalRevision,busy,reading){prepareDrafts()}
    val totalHours = r2(weekEntries.sumOf { it.hours() })
    val totalExpenses = r2(weekExpenses.sumOf { it.amount })
    val totalLabor = r2(totalHours * customerRate)
    val calculatedSubtotal = r2(totalLabor + totalExpenses)
    val subtotal = if (manual) r2(financeNumber(manualAmount) ?: 0.0) else calculatedSubtotal
    val mailMatch = if(mailSourceKey.isBlank())null else
        (BestellingInbox.reviewMatches(state,mailSnapshot)+automaticOffers.mapNotNull{it.match?.takeIf{m->m.direct!=null}})
            .singleOrNull{
                it.candidate.source.key==mailSourceKey&&it.proforma?.id.orEmpty()==mailProformaId&&
                    it.candidate.order==order&&it.candidate.pdfSha256==mailPdfHash
            }
    val mailValid = mailSourceKey.isBlank() || (!manual && mailMatch?.let{ match ->
        val p=match.proforma
        val source=match.direct
        if(p!=null)p.year==selectedYear&&p.week==selectedWeek&&resolveProject(state,p.projectName)==selectedProjectInfo&&
            abs(calculatedSubtotal-p.subtotal)<.005
        else source!=null&&source.year==selectedYear&&source.week==selectedWeek&&source.project==selectedProjectInfo&&
            abs(calculatedSubtotal-source.subtotal)<.005
    }==true)
    val matchesOrder = (order==null||selectedProjectInfo?.let {
        order.matchesInvoice(state,it,selectedYear,selectedWeek,subtotal,reference)
    }==true)&&mailValid
    val matchingProformas = matchingInvoiceProformas(state, selectedProject, selectedYear, selectedWeek, order?.amount ?: subtotal, reference)
    val matchedProforma = matchingProformas.singleOrNull()
    val bestellingUnverified = customer?.workflow?.bestellingRequired == true && (order == null || !matchesOrder)
    val orderKey = reference.substringBefore('/').trim()
    val duplicateOrder = state.billingInvoices.any { orderKey.isNotBlank() && it.reference.substringBefore('/').trim().equals(orderKey, true) }
    val canonicalProject = selectedProjectInfo?.let { "${it.code} - ${it.name}" } ?: selectedProject
    val duplicateWork = BillitManager.duplicateWork(state, canonicalProject, selectedYear, selectedWeek)
    // An explicitly opened, matching local PDF remains a valid review path even
    // when an older automatic mail draft is waiting for its source to return.
    val localOrderReview=order!=null&&mailSourceKey.isBlank()&&matchesOrder
    val automaticValid=if(!automaticSelection)relatedAuto.isEmpty()||localOrderReview else
        activeDraft?.origin?.let{WeeklyFinance.digest(it)==openedAutoOrigin}==true&&
        relatedAuto.singleOrNull()?.id==draftId&&activeOffer!=null&&
        activeOffer.source.label==selectedProject&&activeOffer.source.year==selectedYear&&
        activeOffer.source.week==selectedWeek&&!manual&&abs(subtotal-activeOffer.origin.subtotal)<.005&&
        (activeOffer.match==null||(activeOffer.match==mailMatch&&order!=null&&mailReviewed))
    val canSend = !bestellingUnverified && automaticValid && (!automaticSelection||autoTaxChosen) && (!liveMode || (livePartyId.isNotBlank()&&BillitCreationGate.numberValid(liveNumber.trim())&&state.sentInvoices.none{it.invoiceNumber.equals(liveNumber.trim(),true)})) && !blockedByBillit && !busy && !reading && selectedProject.isNotBlank() && selectedProject in availableProjects && selectedProjectInfo != null && customer != null && subtotal.isFinite() && subtotal > 0 && selectedWeek in 1..LocalDate.of(selectedYear, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) && matchesOrder && (mailSourceKey.isBlank()||mailReviewed) && !duplicateOrder && duplicateWork == null
    val finalDescription = description.ifBlank { "Uitgevoerde werken in W$selectedWeek te ${selectedProject.substringAfter(" - ")}" }
    val btwAmount = r2(subtotal * btwRate / 100.0)
    val grandTotal = r2(subtotal + btwAmount)
    val maxWeek = LocalDate.of(selectedYear, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
    val years = ((minOf(2024, selectedYear - 2))..maxOf(2030, LocalDate.now().year + 3)).map { it.toString() }
    val vatLabel = if (reverseCharge && btwRate == 0.0) "BTW verlegd" else "%${btwRate.toInt()}"
    val vatOptions = listOf("BTW verlegd", "%0", "%6", "%9", "%12", "%21")
    val productionSignature=customer?.workflow?.signatureRequired==true
    val currentReview=listOf(state,selectedProject,selectedYear,selectedWeek,workRevision,weekEntries,expenseSnapshot,
        subtotal,btwRate,grandTotal,reverseCharge,manual,reference,finalDescription,order,mailReviewed,mailSourceKey,mailProformaId,mailPdfHash,mailMatch,
        liveMode,liveNumber.trim(),livePartyId,openedAutoOrigin,activeOffer,autoTaxChosen)
    val reviewValid=reviewed==currentReview
    val productionConsent=liveApproved&&(!productionSignature||liveSignatureChecked)
    fun openReview(){
        reviewed=currentReview;confirmRevision=workRevision;liveApproved=false;liveSignatureChecked=false;confirm=true
    }

    fun openDraft(draft: InvoiceDraft) {
        draftId = draft.id
        openedAutoOrigin=draft.origin?.let{WeeklyFinance.digest(it)}.orEmpty();autoTaxChosen=draft.vatConfirmed
        selectedProject = WeeklyFinance.projectLabel(latestState,draft.project)
        selectedYear = draft.year
        selectedWeek = draft.week
        reference = draft.reference
        description = draft.description
        manual = draft.manualAmount != null
        manualAmount = draft.manualAmount.orEmpty()
        btwRate = draft.vatRate
        reverseCharge = draft.reverseCharge
        orderNumber = ""; orderProject = ""; orderWeek = 0; orderAmount = 0.0; orderYear = 0
        mailSourceKey = ""; mailProformaId = ""; mailReviewed = false; mailPdfHash = ""
        liveMode = false; liveNumber = ""; liveApproved = false
        confirm = false; reviewed = null;orderSheet=false
        if(draft.origin!=null){
            val current=latestState
            val key=draft.year.toString()+"-W"+draft.week
            val freshPlan=WeeklyFinance.plan(current,draft.year,draft.week,WeekStore.load(ctx)[key].orEmpty(),ExpenseStore.load(ctx)[key].orEmpty())
            val offer=WeeklyInvoiceDrafts.currentOffer(current,draft,WeeklyInvoiceDrafts.offers(current,freshPlan,mailSnapshot))
            val match=offer?.match
            val imported=match?.candidate?.order
            if(match!=null&&imported!=null){
                orderNumber=imported.order;orderProject=imported.project;orderWeek=imported.week
                orderAmount=imported.amount;orderYear=imported.year?:0
                mailSourceKey=match.candidate.source.key;mailProformaId=match.proforma?.id.orEmpty()
                mailPdfHash=match.candidate.pdfSha256.orEmpty()
                // Complete, unambiguous exact-year automatic matches do not require a separate approval sheet.
                // Final Billit confirmation and uncached source revalidation still apply.
                mailReviewed=imported.year==draft.year;orderSheet=!mailReviewed
            }
            message=if(offer==null)"Taslak kaynağı değişti veya Bestelling doğrulanamadı. Gönderim kapalı."
                else "Otomatik taslak açıldı. BTW ve fatura bilgilerini kontrol edin."
            messageError=offer==null
        }
    }

    fun saveDraft() {
        try{
            DataFiles.withLock{
                val current=latestState
                check(Store.load(ctx)==current){"Kayıtlar değişti; yeniden kontrol edin."}
                val project=resolveProject(current,selectedProject)?:error("Proje bulunamadı.")
                val related=current.invoiceDrafts.filter{it.year==selectedYear&&it.week==selectedWeek&&resolveProject(current,it.project)==project}
                check(related.size<=1){"Birden fazla taslak var. Önce kayıtları kontrol edin."}
                val existing=related.singleOrNull()
                if(existing?.origin!=null){
                    check(automaticSelection&&draftId==existing.id){"Kayıtlı otomatik taslağı açın."}
                    check(!manual){"Otomatik taslak tutarı Werkbon ve fişlerden hesaplanır."}
                    check(WeeklyFinance.digest(existing.origin)==openedAutoOrigin)
                }
                check(!automaticSelection||existing?.origin!=null){"Otomatik taslak değişti."}
                val draft=InvoiceDraft(existing?.id?:java.util.UUID.randomUUID().toString(),
                    selectedProject,selectedYear,selectedWeek,reference.trim(),description.trim(),
                    manualAmount.takeIf{manual},btwRate,reverseCharge,existing?.origin,autoTaxChosen)
                latestOnChange(current.copy(invoiceDrafts=if(existing==null)current.invoiceDrafts+draft
                    else current.invoiceDrafts.map{if(it.id==existing.id)draft else it}))
                draftId=draft.id
                message="Fatura taslağı telefona kaydedildi.";messageError=false
            }
        }catch(e:Exception){message=e.message.orEmpty();messageError=true}
    }

    fun sendInvoice() {
        if (!canSend || busy || !reviewValid || (liveMode&&!productionConsent)) return
        if(confirmRevision!=workRevision||WeekStore.changes.value!=workRevision||ExpenseStore.load(ctx)[weekKey].orEmpty()!=expenseSnapshot){
            confirm=false;message="Saatler güncellendi. Yeni tutarı kontrol edip tekrar onaylayın.";messageError=true
            return
        }
        val mailPreflight:(suspend ()->Unit)?=if(mailSourceKey.isBlank())null else {
            val expected=mailMatch?:return
            suspend { BestellingInbox.verifyBeforeIssue(ctx,expected) }
        }
        confirm = false
        busy = true
        val sequenceNumber = String.format(Locale.ROOT, "%02d", availableProjects.indexOf(selectedProject) + 1)
        val counterStr = String.format(Locale.ROOT, "%03d", state.sentInvoices.size + 1)
        val production=liveMode
        val invNumber = if(production)liveNumber.trim() else "${selectedYear}W${selectedWeek}-${sequenceNumber}-${counterStr}"
        BillitManager.sendInvoice(ctx, state, canonicalProject, invNumber, grandTotal, btwRate, subtotal,
            reference.trim(), finalDescription, reverseCharge, { busy = false }, expectedWorkRevision=workRevision,
            environment=if(production)InvoiceEnvironment.PRODUCTION else InvoiceEnvironment.SANDBOX,
            approvedProduction=production&&productionConsent,approvedPartyId=if(production)livePartyId else "",
            selectedWorkYear=selectedYear,selectedWorkWeek=selectedWeek,expectedExpenses=expenseSnapshot,
            bestelling=order,beforeReserve=mailPreflight) { responseState ->
            // The journal already persisted and verified the merged ledger and proforma.
            val issuedDraftId = draftId
            latestOnChange(responseState.copy(invoiceDrafts = responseState.invoiceDrafts.filterNot { it.id == issuedDraftId ||
                (it.origin!=null&&it.year==selectedYear&&it.week==selectedWeek&&resolveProject(responseState,it.project)==selectedProjectInfo) }))
            draftId = "";openedAutoOrigin="";autoTaxChosen=false
            message = if(production)"Canlı fatura Billit'te oluşturuldu ve doğrulandı: $invNumber. Teslimi ayrıca kontrol edin." else "Fatura Billit sandbox'a kaydedildi: $invNumber"
            messageError = false
            if(production){liveNumber="";liveMode=false;liveApproved=false}
        }
    }

    AdmScreen {
        if(pendingResult.isFailure)FinanceNotice("Billit işlem kaydı okunamadı. Tekrar gönderim güvenlik nedeniyle kapalı; kayıtları silmeden kurtarma gerekli.",true)
        pendingResult.getOrNull()?.let{record->BillitPendingPanel(record,busy,latestOnChange)}
        AdmCard {
            AdmSection("Haftalık fatura hazırlığı",Icons.Default.ReceiptLong)
            AdmWeekPicker(selectedYear,selectedWeek){y,w->
                if(!busy&&!reading)openDraft(InvoiceDraft("","",y,w,"","",null,0.0,true))
            }
            val weekDrafts=state.invoiceDrafts.filter{it.year==selectedYear&&it.week==selectedWeek&&it.origin!=null}
            val readyDrafts=weekDrafts.filter{WeeklyInvoiceDrafts.currentOffer(state,it,automaticOffers)!=null}
            val staleDrafts=weekDrafts.filterNot{it in readyDrafts}
            AdmSection("Faturaya hazır taslaklar",Icons.Default.EditNote)
            val noticeStatus by InvoiceReadyNotices.status.collectAsState()
            if(noticeStatus.isNotBlank())Text(noticeStatus,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(readyDrafts.isEmpty())Text("Bu haftada otomatik hazır taslak yok.",style=MaterialTheme.typography.bodySmall)
            readyDrafts.forEach{draft->
                val offer=WeeklyInvoiceDrafts.currentOffer(state,draft,automaticOffers)
                AdmListRow("Taslak · "+draft.project,if(offer==null)"Kaynak kontrolü gerekli" else
                    (if(offer.match==null)"Doğrudan" else "Bestelling eşleşti")+" · "+money(offer.origin.subtotal)+" · KDV hariç",
                    Icons.Default.Description,modifier=Modifier.testTag("auto-invoice-"+draft.id),
                    onClick={if(!busy&&!reading)openDraft(draft)},trailing={
                        IconButton({deletingDraft=draft},enabled=!busy&&!reading){Icon(Icons.Default.DeleteOutline,"Otomatik taslağı sil")}
                    })
            }
            val waiting=pendingOrders.filterNot{it.decision.closed}
            val closed=pendingOrders.filter{it.decision.closed}
            if(waiting.isNotEmpty()){
                AdmSection("Bestelling bekleyenler",Icons.Default.HourglassEmpty)
                waiting.forEach{row->PendingBestellingRow(row){note,done->onChange(WeeklyInvoiceDrafts.changePending(state,row,note,done))}}
            }
            if(closed.isNotEmpty()){
                AdmSection("Kapatılan Bestelling kayıtları",Icons.Default.History)
                closed.forEach{row->PendingBestellingRow(row){note,done->onChange(WeeklyInvoiceDrafts.changePending(state,row,note,done))}}
            }
            val unresolved=weeklyPlan.sources.filter{source->!source.customer.workflow.bestellingRequired&&automaticOffers.none{it.source.key==source.key}}
            if(staleDrafts.isNotEmpty()||unresolved.isNotEmpty()||weeklyPlan.warnings.isNotEmpty()){
                AdmSection("Belge ve kayıt kontrolü",Icons.Default.Info)
                weeklyPlan.warnings.forEach{FinanceNotice(it,true)}
                unresolved.forEach{source->AdmListRow(source.label,"Haftalık belge veya müşteri eşleşmesini kontrol edin.",Icons.Default.Info)}
                staleDrafts.forEach{draft->AdmListRow(draft.project,"Kaynak değişti · yeniden kontrol edin",Icons.Default.Edit,
                    onClick={if(!busy&&!reading)openDraft(draft)},trailing={
                        IconButton({deletingDraft=draft},enabled=!busy&&!reading){Icon(Icons.Default.DeleteOutline,"Otomatik taslağı sil")}
                    })}
            }
            AdmAction("Taslakları yenile",{prepareDrafts(true)},icon=Icons.Default.Refresh,primary=false,enabled=!busy&&!reading&&!blockedByBillit)
            AdmDivider()
            AdmSection("Fatura oluştur", Icons.Default.ReceiptLong)
            AdmAction(if (reading) "PDF okunuyor…" else "Bestelling PDF yükle", ::openOrderPdf, Modifier.fillMaxWidth(), Icons.Default.PictureAsPdf, primary = false, enabled = !busy && !reading)
            BestellingInboxPanel(state,enabled=!busy&&!reading,port=inbox,onLocalPdf=::openOrderPdf){match->
                val p=match.proforma
                val imported=match.candidate.order
                if(p!=null&&imported!=null){
                    val auto=state.invoiceDrafts.singleOrNull{it.origin!=null&&it.year==p.year&&it.week==p.week&&
                        resolveProject(state,it.project)==resolveProject(state,p.projectName)&&it.reference==imported.reference}
                    if(auto!=null)openDraft(auto) else {
                    draftId="";openedAutoOrigin="";autoTaxChosen=false;confirm=false;reviewed=null
                    selectedYear=p.year;selectedWeek=p.week
                    val project=resolveProject(state,p.projectName)
                    selectedProject=if(project!=null)TeamProjectKeys.label(project) else p.projectName
                    orderNumber=imported.order;orderProject=imported.project;orderWeek=imported.week;orderAmount=imported.amount
                    orderYear=imported.year?:0
                    mailSourceKey=match.candidate.source.key;mailProformaId=p.id;mailReviewed=false;mailPdfHash=match.candidate.pdfSha256.orEmpty()
                    reference=imported.reference;description="";manual=false
                    message="E-posta adayı seçildi. Kaynağı, yılı ve güncel tutarı doğrulayın.";messageError=false;orderSheet=true
                    }
                }
            }
            Picker("Proje", selectedProject.ifBlank { "Proje seçin" }, availableProjects, { label->
                if(label!=selectedProject&&!busy&&!reading){
                    val existing=state.invoiceDrafts.singleOrNull{it.year==selectedYear&&it.week==selectedWeek&&resolveProject(state,it.project)==resolveProject(state,label)}
                    openDraft(existing?:InvoiceDraft("",label,selectedYear,selectedWeek,"","",null,0.0,true))
                }
            }, Modifier.fillMaxWidth())
            if (customer?.proformaRequired == false) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FinanceStatus("Proformasız")
                    Text("Doğrudan haftalık fatura", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (order != null) {
                AdmListRow(order.reference, if (matchesOrder) "Sipariş eşleşti · ${money(order.amount)}" else "Eşleşmeyi kontrol edin · ${money(order.amount)}", Icons.Default.FactCheck, onClick = { orderSheet = true })
            }
            if (availableProjects.isEmpty() && order == null) Text("Bu haftada çalışma kaydı yok. Werkbon ekranından kayıt ekleyin.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (message.isNotBlank()) FinanceNotice(message, messageError)
        FinanceSummary(totalHours, customerRate, totalExpenses)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("BTW (KDV)", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Picker("Vergi", if(automaticSelection&&!autoTaxChosen)"BTW seçin" else vatLabel, vatOptions, { value -> reverseCharge = value == "BTW verlegd"; btwRate = if (reverseCharge) 0.0 else value.removePrefix("%").toDouble();autoTaxChosen=true }, Modifier.width(190.dp))
        }
        AdmCard(padding = 10.dp) {
            Column {
            if (manual) FinanceAmountRow("Manuel tutar", subtotal, Icons.Default.Edit)
            else {
                FinanceAmountRow("İşçilik · ${hoursText(totalHours)} × ${money(customerRate)}", totalLabor, Icons.Default.Schedule)
                FinanceAmountRow("Giderler", totalExpenses, Icons.Default.Receipt)
            }
            AdmDivider()
            FinanceAmountRow("Ara toplam", subtotal)
            FinanceAmountRow(if (reverseCharge) "BTW verlegd · %0" else "BTW · %${btwRate.toInt()}", btwAmount)
            AdmDivider()
            FinanceAmountRow("Toplam", grandTotal, Icons.Default.AccountBalanceWallet, strong = true)
            }
        }
        AdmCard(padding = 0.dp) {
            AdmListRow("Referans ve açıklama", reference.ifBlank { "İsteğe bağlı açıklama veya manuel tutar" }, Icons.Default.EditNote, onClick = { if (!busy) detailSheet = true })
        }
        if (selectedProject.isNotBlank() && selectedProject !in availableProjects) FinanceNotice("Bu projeye ait çalışma seçilen haftada bulunamadı. Yıl ve haftayı kontrol edin.", true)
        if (selectedProject.isNotBlank() && customer == null) FinanceNotice("Bu projeye bağlı müşteri bulunamadı veya müşteri adı birden fazla kayıtla eşleşiyor. Projeler ekranında müşteri bağlantısını kontrol edin.", true)
        if(!automaticValid)FinanceNotice("Otomatik taslağın kaynağı veya siparişi değişti ya da kontrolü eksik. Taslağı yeniden açın.",true)
        if(automaticSelection&&!autoTaxChosen)FinanceNotice("Otomatik taslak için BTW rejimini seçin.")
        if (bestellingUnverified) FinanceNotice("Bu müşteri için Bestelling zorunlu. Postayı yenileyin veya sipariş PDF’sini yükleyin. Referans doğrulanınca fatura gönderilebilir.")
        if (customer?.workflow?.signatureRequired == true) FinanceNotice("Bu müşteri imzalı Werkbon istiyor. Fatura öncesi imzaları kontrol edin.")
        if (order != null && !matchesOrder) FinanceNotice("PDF'teki proje, hafta, referans veya tutar seçilen kayıtla uyuşmuyor. Sipariş ayrıntılarını açarak kontrol edin.", true)
        if (manual && (financeNumber(manualAmount) == null || subtotal <= 0)) FinanceNotice("Manuel tutara sıfırdan büyük bir sayı girin.", true)
        if (duplicateOrder) FinanceNotice("Bu sipariş numarası daha önce gönderilmiş. Tekrar gönderilemez.", true)
        if (duplicateWork != null) FinanceNotice("Bu çalışma daha önce faturalanmış: ${duplicateWork.invoiceNumber}." +
            if(duplicateWork.testArchived) " Kayıt test arşivinde; çift gönderim engeli devam ediyor." else "", true)
        if(livePartyId.isNotBlank())AdmCard{
            AdmSection("Fatura ortamı",Icons.Default.Shield)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                AdmAction("Test",{liveMode=false;liveApproved=false},Modifier.weight(1f),primary=!liveMode,enabled=!busy)
                AdmAction("Canlı",{liveMode=true;liveApproved=false},Modifier.weight(1f),primary=liveMode,enabled=!busy)
            }
            if(liveMode){
                FinanceNotice("Canlı pilot · Party ID $livePartyId. Gerçek fatura oluşur. Billit'in otomatik gönderimi açıksa müşteri ayrıca işlem yapmadan belgeyi alabilir.",true)
                AdmField("Billit sıradaki fatura numarası",liveNumber,{liveNumber=it},icon=Icons.Default.Tag,placeholder="Billit hesabından doğrulayın")
                Text("Test sayacı kullanılmaz. Billit'teki sırayı ve eski faturaları kontrol edin.",style=MaterialTheme.typography.bodySmall)
            }
        }
        AdmAction(if (draftId.isBlank()) "Fatura taslağını kaydet" else "Taslak değişikliklerini kaydet",
            ::saveDraft, Modifier.fillMaxWidth(), Icons.Default.Save, primary = false,
            enabled = !busy && !reading && selectedProjectInfo != null && customer != null)
        if (state.invoiceDrafts.any{it.origin==null}) {
            AdmSection("Yerel fatura taslakları", Icons.Default.EditNote)
            AdmCard(padding = 0.dp) {
                state.invoiceDrafts.filter{it.origin==null}.asReversed().forEachIndexed { index, draft ->
                    if (index > 0) AdmDivider()
                    AdmListRow(draft.project, "${draft.year} · Hafta ${draft.week} · Düzenle", Icons.Default.Edit,
                        onClick = { if (!busy && !reading) openDraft(draft) }, trailing = {
                            IconButton({ deletingDraft = draft }, enabled = !busy && !reading) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Fatura taslağını sil")
                            }
                        })
                }
            }
            if (draftId.isNotBlank()) AdmAction("Yeni fatura taslağı", {
                openDraft(InvoiceDraft("", "", WeekNav.year, WeekNav.week, "", "", null, 0.0, true))
            }, icon = Icons.Default.Add, primary = false, enabled = !busy && !reading)
        }
        AdmAction(if (busy) "Billit işlemi devam ediyor…" else if(liveMode)"Canlı faturayı oluştur" else "Faturayı Billit'e gönder", { openReview() }, Modifier.fillMaxWidth(), Icons.Default.CloudUpload, enabled = canSend)
        Text(if(liveMode)"Billit canlı · gerçek fatura" else "Billit sandbox · test ortamı", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally))
        AdmSection("Fatura geçmişi", Icons.Default.History)
        if (state.sentInvoices.any{it.testArchived}) Text("${state.sentInvoices.count{it.testArchived}} test faturası arşivde · Ayarlar → Billit entegrasyonu → Test kayıtları",
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(hiddenInvoices.isNotEmpty())AdmListRow("Kaldırılan yerel fatura kayıtları",hiddenInvoices.size.toString(),
            Icons.Default.History,onClick={closedHistory=true})
        if (state.visibleInvoices.isEmpty()) AdmEmpty("Henüz fatura yok", "Billit'e aktardığınız faturalar burada listelenir.", Icons.Default.ReceiptLong)
        else {
            AdmField("", historyQuery, { historyQuery = it }, icon = Icons.Default.Search, placeholder = "Fatura, proje veya müşteri ara")
            val invoices = state.visibleInvoices.asReversed().filter { "${it.invoiceNumber} ${it.projectName} ${it.customerName} ${it.reference}".contains(historyQuery, true) }
            if (invoices.isEmpty()) AdmEmpty("Sonuç bulunamadı", "Fatura numarası, proje veya müşteri adıyla arayın.", Icons.Default.SearchOff)
            else AdmCard(padding = 0.dp) {
                invoices.forEachIndexed { index, inv ->
                    if (index > 0) AdmDivider()
                    AdmListRow(inv.invoiceNumber, "${inv.projectName}\n${inv.customerName}", Icons.Default.ReceiptLong, trailing = {
                        FinanceTrailing(inv.amount)
                    }, onClick = { historyRecord = inv })
                }
            }
        }
    }

    if (detailSheet) AdmSheet("Referans ve açıklama", { detailSheet = false }, "Faturada kullanılacak bilgiler") {
        if(automaticSelection&&activeDraft?.origin?.approvalHash?.isNotBlank()==true)
            AdmListRow("Bestelling referansı",reference,Icons.Default.Tag)
        else AdmField("Referans (isteğe bağlı)", reference, { reference = it }, icon = Icons.Default.Tag, placeholder = "BE26… / E26…")
        AdmField("Açıklama (isteğe bağlı)", description, { description = it }, icon = Icons.Default.Notes, multiline = true, placeholder = finalDescription)
        if(!automaticSelection)Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Manuel tutar", style = MaterialTheme.typography.titleSmall); Text("BTW hariç toplamı kendiniz girin", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Switch(manual, { checked -> manual = checked; if (checked && manualAmount.isBlank()) manualAmount = calculatedSubtotal.toString() })
        }
        if (manual) AdmField("Tutar (€)", manualAmount, { manualAmount = it }, icon = Icons.Default.Euro, keyboardType = KeyboardType.Decimal)
        AdmAction("Tamam", { detailSheet = false }, Modifier.fillMaxWidth(), Icons.Default.Check)
    }

    if (orderSheet && order != null) AdmSheet("Sipariş kontrolü", { orderSheet = false }, order.reference) {
        FinanceAmountRow("PDF tutarı (BTW hariç)", order.amount, Icons.Default.PictureAsPdf, strong = true)
        FinanceAmountRow("Seçilen kayıt tutarı", subtotal, Icons.Default.Receipt)
        Text("Proje: ${order.project} · Hafta: ${order.week}", style = MaterialTheme.typography.bodyMedium)
        Text("Çalışma yılı: $selectedYear", style = MaterialTheme.typography.titleSmall)
        FinanceNotice(if(order.year!=null)"PDF çalışma yılı: "+order.year else "PDF'de çalışma yılı yok; çalışma yılını doğrulayın.")
        if(mailSourceKey.isNotBlank()){
            mailMatch?.let{Text("E-posta: "+it.candidate.source.sender,style=MaterialTheme.typography.bodySmall)}
            FinanceNotice(if(mailValid)"PDF, haftalık kayıt ve güncel tutar eşleşiyor; gönderimden önce kaynak yeniden doğrulanacak." else "Posta adayı artık eşleşmiyor, tarama eksik veya PDF değişti. Yeniden kontrol edin.",!mailValid)
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(checked=mailReviewed,onCheckedChange={mailReviewed=it},enabled=mailValid&&!busy,modifier=Modifier.testTag("bestelling-review-confirm"))
                Text("Orijinal e-posta kaynağını, PDF'yi ve çalışma yılını doğruladım.",style=MaterialTheme.typography.bodySmall)
            }
        }
        FinanceNotice(if (matchesOrder) "Proje, hafta, referans ve tutar eşleşiyor." else "Seçilen kayıt PDF ile uyuşmuyor.", !matchesOrder)
        if (matchedProforma != null && matchesOrder) {
            Text("${proformaDocumentLabel(state, matchedProforma)} eşleşti", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (requiresProforma(state, matchedProforma) && matchedProforma.reference.isBlank()) AdmAction("Bestelling referansını kaydet", {
                onChange(state.copy(proformas = state.proformas.map { if (it.id == matchedProforma.id) it.copy(reference = order.reference) else it }))
            }, Modifier.fillMaxWidth(), Icons.Default.TaskAlt, primary = false, enabled = !busy && !duplicateOrder && duplicateWork == null && (mailSourceKey.isBlank()||mailReviewed))
        } else Text("Tek bir proforma eşleşmedi. Doğrudan fatura oluşturabilirsiniz.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AdmAction("Bestelling tutarını kullan", { manual = true; manualAmount = order.amount.toString() }, Modifier.fillMaxWidth(), Icons.Default.Euro, primary = false, enabled = !busy && mailSourceKey.isBlank())
        AdmAction("Kontrolü tamamla", { orderSheet = false }, Modifier.fillMaxWidth(), Icons.Default.Check)
        TextButton(onClick = { orderNumber = ""; orderYear=0;mailSourceKey="";mailProformaId="";mailReviewed=false;mailPdfHash="";reference = ""; message = ""; orderSheet = false }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("PDF seçimini kaldır") }
    }

    if (confirm) AdmSheet("Faturayı kontrol edin", { confirm = false }, if(liveMode)"CANLI · gerçek fatura oluşturulacak" else "Billit sandbox'a aktarılacak") {
        Text(canonicalProject, style = MaterialTheme.typography.titleMedium)
        Text("$selectedYear · Hafta $selectedWeek", style = MaterialTheme.typography.bodyMedium)
        Text(customer?.name.orEmpty(), style = MaterialTheme.typography.bodyMedium)
        if (reference.isNotBlank()) FinanceNotice(reference)
        if (customer?.workflow?.signatureRequired == true) FinanceNotice("İmzalı Werkbonu kontrol edin.")
        Text(finalDescription, style = MaterialTheme.typography.bodyMedium)
        FinanceAmountRow("Ara toplam", subtotal)
        FinanceAmountRow(vatLabel, btwAmount)
        AdmDivider()
        FinanceAmountRow("Toplam", grandTotal, strong = true)
        if(!reviewValid)FinanceNotice("Fatura bilgileri değişti. Geri dönüp yeni tutarı tekrar kontrol edin.",true)
        if(liveMode){
            Text("Fatura no: "+liveNumber.trim()+" · Party ID "+livePartyId,style=MaterialTheme.typography.titleSmall)
            Text("Firma: "+state.compName+" · "+state.compBtw,style=MaterialTheme.typography.bodySmall)
            Text("Müşteri BTW: "+customer?.btw.orEmpty(),style=MaterialTheme.typography.bodySmall)
            if(productionSignature)Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(liveSignatureChecked,{liveSignatureChecked=it},enabled=reviewValid)
                Text("Müşterinin istediği imzalı Werkbonu kontrol ettim.",style=MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(liveApproved,{liveApproved=it},enabled=reviewValid)
                Text("Canlı firmayı, fatura sırasını, tutarları, önceki faturaları ve Billit otomatik gönderim ayarını kontrol ettim. Bu gerçek faturanın oluşturulmasını onaylıyorum.",style=MaterialTheme.typography.bodySmall)
            }
        }
        AdmAction(if(liveMode)"Onayla · gerçek fatura oluştur" else "Onayla ve gönder", { sendInvoice() }, Modifier.fillMaxWidth(), Icons.Default.CloudUpload, enabled = canSend&&reviewValid&&(!liveMode||productionConsent))
        AdmAction("Geri dön", { confirm = false }, Modifier.fillMaxWidth(), primary = false)
    }

    deletingDraft?.let { draft ->
        AdmConfirm("Fatura taslağını sil", "Telefondaki taslak silinecek.", "Sil",
            onDismiss = { deletingDraft = null }, onConfirm = {
                val current = latestState
                runCatching{DataFiles.withLock{
                    TeamCorrectionSync.requireLocalDraftStable(ctx)
                    BillitInvoiceJournal.requireClear(ctx)
                    check(Store.load(ctx)==current){"Kayıtlar değişti."}
                    latestOnChange(WeeklyInvoiceDrafts.remove(current,draft))
                }}.onFailure{message=it.message.orEmpty();messageError=true}
                if (draftId == draft.id) openDraft(InvoiceDraft("", "", WeekNav.year, WeekNav.week, "", "", null, 0.0, true))
                deletingDraft = null
            })
    }

    if(closedHistory&&historyRecord==null)AdmSheet("Kaldırılan yerel faturalar",{closedHistory=false}){
        hiddenInvoices.forEach{inv->
            AdmListRow(inv.invoiceNumber,inv.projectName,Icons.Default.ReceiptLong,onClick={historyRecord=inv})
        }
    }
    historyRecord?.let { inv ->
        AdmSheet("Fatura kaydı", { historyRecord = null }, inv.invoiceNumber) {
            FinanceStatus(if(inv.environment==InvoiceEnvironment.PRODUCTION)"Billit'te oluşturuldu" else "Billit'e aktarıldı", completed = true)
            if(inv.billitOrderId>0)Text("Billit ID "+inv.billitOrderId,style=MaterialTheme.typography.bodySmall)
            if(inv.environment==InvoiceEnvironment.PRODUCTION)FinanceNotice("Oluşturuldu kaydı müşteriye teslim edildiği anlamına gelmez. Teslimi Billit'ten kontrol edin.")
            Text(invoiceEnvironmentLabel(inv.environment),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text(inv.customerName, style = MaterialTheme.typography.titleMedium)
            Text(inv.projectName, style = MaterialTheme.typography.bodyMedium)
            Text(inv.date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (inv.reference.isNotBlank()) FinanceNotice(inv.reference)
            FinanceAmountRow("Fatura toplamı", inv.amount, strong = true)
            if(inv.billitOrderId>0&&inv.billitExternalKey.isNotBlank()&&!inv.testArchived)BillitDeliveryPanel(inv)
            if(inv.billitOrderId==0L&&inv.environment!=InvoiceEnvironment.PRODUCTION)AdmAction("Yerel kaydı düzenle", {
                editingInvoice = inv; historyRecord = null
                editInvNumber = inv.invoiceNumber; editCustomerName = inv.customerName
                editProjectName = inv.projectName; editAmount = inv.amount.toString()
            }, Modifier.fillMaxWidth(), Icons.Default.Edit, primary = false)
            if(SandboxInvoiceWithdrawal.available(state,inv)){
                Text("Billit Sandbox’ta bu faturayı kaldırdıktan sonra burada doğrulayın. İşlem bir kez kullanılabilir.",
                    style=MaterialTheme.typography.bodySmall)
                if(withdrawalError.isNotBlank())FinanceNotice(withdrawalError,true)
                AdmAction("Sandbox kaydını doğrula ve saatleri aç",{
                    withdrawing=true
                    withdrawalError=""
                    val snapshot=latestState
                    scope.launch{
                        try{
                            val connection=BillitInvoiceTransport.credentials(ctx,snapshot,InvoiceEnvironment.SANDBOX)
                            withContext(Dispatchers.IO){SandboxInvoiceWithdrawal.verifyAbsent(connection,snapshot,inv)}
                            DataFiles.withLock{
                                BillitInvoiceJournal.requireClear(ctx)
                                val current=latestState
                                check(current.billitApiKey==snapshot.billitApiKey&&current.billitPartyId==snapshot.billitPartyId){
                                    "Sandbox bağlantısı değişti. Tekrar deneyin."
                                }
                                latestOnChange(SandboxInvoiceWithdrawal.release(current,inv))
                            }
                            historyRecord=null
                        }catch(e:kotlinx.coroutines.CancellationException){throw e}
                        catch(e:Exception){withdrawalError=e.message?:"Sandbox kaydı doğrulanamadı."}
                        finally{withdrawing=false}
                    }
                },icon=Icons.Default.LockOpen,primary=false,enabled=!withdrawing)
            }
            AdmField("Yerel not",invoiceNote,{invoiceNote=it.take(500)})
            fun saveLocalHistory(hidden:Boolean){
                val latest=latestState
                if(latest.sentInvoices.count{it==inv}==1){
                    latestOnChange(latest.copy(sentInvoices=latest.sentInvoices.map{
                        if(it==inv)it.copy(localHidden=hidden,localNote=invoiceNote.trim()) else it
                    }))
                    historyRecord=null
                }
            }
            AdmAction("Yerel notu kaydet",{saveLocalHistory(inv.localHidden)},primary=false)
            AdmAction(if(inv.localHidden)"Geçmişe geri al" else "Yerel listeden kaldır",{
                saveLocalHistory(!inv.localHidden)
            },primary=false)
            AdmAction("Kapat", { historyRecord = null }, Modifier.fillMaxWidth())
        }
    }
    editingInvoice?.let { original ->
        val editedAmount = financeNumber(editAmount)
        val numberUsed = state.sentInvoices.any { it.invoiceNumber == editInvNumber.trim() && it != original }
        AdmSheet("Yerel fatura kaydını düzenle", { editingInvoice = null }, original.invoiceNumber) {
            FinanceNotice("Bu değişiklik yalnızca uygulamadaki listeye uygulanır. Billit'teki fatura değişmez.")
            AdmField("Fatura numarası", editInvNumber, { editInvNumber = it }, icon = Icons.Default.Tag)
            AdmField("Müşteri adı", editCustomerName, { editCustomerName = it }, icon = Icons.Default.Business)
            AdmField("Proje adı", editProjectName, { editProjectName = it }, icon = Icons.Default.Folder)
            AdmField("Tutar (€)", editAmount, { editAmount = it }, keyboardType = KeyboardType.Decimal, icon = Icons.Default.Euro)
            if (numberUsed) FinanceNotice("Bu fatura numarası başka bir kayıtta kullanılıyor.", true)
            AdmAction("Kaydet", {
                if (editedAmount != null && editedAmount > 0 && !numberUsed) {
                    onChange(state.copy(sentInvoices = state.sentInvoices.map {
                        if (it == original) it.copy(invoiceNumber = editInvNumber.trim(), customerName = editCustomerName.trim(), projectName = editProjectName.trim(), amount = editedAmount) else it
                    }))
                    editingInvoice = null
                }
            }, Modifier.fillMaxWidth(), Icons.Default.Check, enabled = editInvNumber.isNotBlank() && editCustomerName.isNotBlank() && editProjectName.isNotBlank() && editedAmount != null && editedAmount > 0 && !numberUsed)
            AdmAction("İptal", { editingInvoice = null }, Modifier.fillMaxWidth(), primary = false)
        }
    }
}
