package com.admtechnics.werkbon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.temporal.IsoFields

internal object SandboxReset {
    data class Period(val year: Int, val week: Int)

    fun periods(year: Int, week: Int): List<Period> {
        val previous = mondayOf(year, week).minusWeeks(1)
        return listOf(
            Period(previous.get(IsoFields.WEEK_BASED_YEAR), previous.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)),
            Period(year, week)
        )
    }

    fun legacyCandidates(state: AppState, periods: List<Period>): List<SentInvoice> =
        state.sentInvoices.filter { invoice ->
            if (invoice.environment!=InvoiceEnvironment.UNKNOWN || state.isClearedLegacyTestInvoice(invoice) ||
                !invoice.invoiceNumber.matches(Regex("[A-Za-z0-9_-]{1,120}")) ||
                state.sentInvoices.count{it.invoiceNumber.equals(invoice.invoiceNumber,true)}!=1 ||
                resolveProject(state,invoice.projectName)==null) return@filter false
            val prefix=Regex("""^(\d{4})W(\d{1,2})-""").find(invoice.invoiceNumber)
            val year=invoice.workYear.takeIf{it>0}?:prefix?.groupValues?.get(1)?.toIntOrNull()
            val week=invoice.workWeek.takeIf{it>0}?:prefix?.groupValues?.get(2)?.toIntOrNull()
            periods.any{it.year==year&&it.week==week}
        }

    fun legacyAbsent(connection: BillitLiveConnection, invoice: SentInvoice,
        get:(BillitLiveConnection,String,InvoiceEnvironment)->org.json.JSONObject=BillitLiveReadOnly::get
    ): Boolean {
        require(invoice.environment==InvoiceEnvironment.UNKNOWN)
        val fields=buildList {
            add("OrderNumber" to invoice.invoiceNumber)
            if(invoice.billitExternalKey.isNotBlank())add("ExternalProviderID" to invoice.billitExternalKey)
        }
        return fields.all { (field,value) ->
            val response=get(connection,BillitLiveReadOnly.filterPath(field,value),InvoiceEnvironment.SANDBOX)
            BillitLiveReadOnly.orders(response,field,value).isEmpty()
        }
    }

    fun apply(state: AppState, verified: List<SentInvoice>, periods: List<Period>,
              work: Map<String,List<WorkEntry>>, expenses: Map<String,List<Expense>>,
              verifiedLegacy: List<SentInvoice> = emptyList()): AppState {
        require(verified.all { SandboxInvoiceWithdrawal.canVerify(state,it) }) {
            "Test faturası listesi değişti. Temizliği yeniden çalıştırın."
        }
        require(legacyCandidates(state,periods).containsAll(verifiedLegacy)) {
            "Eski fatura kayıtları değişti. Temizliği yeniden çalıştırın."
        }
        val cleared = verified.map { it.invoiceNumber }.toSet()
        var next = state.copy(
            releasedSandboxInvoices = state.releasedSandboxInvoices + cleared,
            clearedSandboxInvoices = state.clearedSandboxInvoices + cleared,
            clearedLegacyTestInvoices = state.clearedLegacyTestInvoices + verifiedLegacy.map { it.invoiceNumber }
        )
        for (period in periods) {
            val key = "${period.year}-W${period.week}"
            val plan = WeeklyFinance.plan(next, period.year, period.week, work[key].orEmpty(), expenses[key].orEmpty())
            next = WeeklyFinance.refresh(next, plan).state
        }
        return next
    }
}

@Composable
internal fun SandboxResetPanel(state: AppState, onChange: (AppState) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentState by rememberUpdatedState(state)
    val update by rememberUpdatedState(onChange)
    var year by rememberSaveable { mutableIntStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableIntStateOf(WeekNav.week) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    val periods = SandboxReset.periods(year,week)
    val legacy = remember(state,periods) { SandboxReset.legacyCandidates(state,periods) }

    AdmCard {
        AdmSection("Test faturalarını toplu temizle", Icons.Default.Refresh)
        Text("Billit Sandbox’ta kaldırıldığı doğrulanan faturalar APK geçmişinden çıkarılır. Seçilen hafta ile önceki haftanın proformaları kayıtlı saat ve fişlerden hazırlanır.")
        AdmWeekPicker(year, week) { y,w -> if (!busy) { year = y; week = w } }
        if(legacy.isNotEmpty())Text("Bu iki haftada ${legacy.size} eski fatura da numarasıyla Sandbox’ta kontrol edilir.")
        if (busy) LinearProgressIndicator()
        if (result.isNotBlank()) FinanceNotice(result)
        if (problem.isNotBlank()) FinanceNotice(problem,true)
        AdmAction("Temizle ve iki haftayı hazırla", { confirm=true }, icon=Icons.Default.Refresh, enabled=!busy)
    }
    if (confirm) AdmConfirm("Test faturalarını temizle",
        if(legacy.isEmpty())"Yalnız doğrulanan test faturaları temizlenir. Çalışma saatleri, fişler ve orijinal PDF’ler korunur."
        else "İki haftadaki ${legacy.size} eski kaydın test faturası olduğunu doğruluyorsunuz. APK, numaralarını Sandbox’ta arar. Canlı fatura koruması devam eder.",
        "Temizle",{
            confirm=false
            busy=true
            problem=""
            result=""
            val snapshot=currentState
            scope.launch {
                try {
                    val candidates = snapshot.sentInvoices.filter {
                        it.environment==InvoiceEnvironment.SANDBOX&&!snapshot.isClearedSandboxInvoice(it)
                    }
                    val (verified,verifiedLegacy) = withContext(Dispatchers.IO) {
                        val checkable = candidates.filter { SandboxInvoiceWithdrawal.canVerify(snapshot,it) }
                        val pending = checkable.filterNot { snapshot.isReleasedSandboxInvoice(it) }
                        val connection = if(pending.isEmpty()&&legacy.isEmpty()) null else runCatching {
                            BillitInvoiceTransport.credentials(context,snapshot,InvoiceEnvironment.SANDBOX)
                        }.getOrNull()
                        val absent = if(connection==null) emptyList() else pending.filter { invoice ->
                            try { SandboxInvoiceWithdrawal.isAbsent(connection,snapshot,invoice) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { false }
                        }
                        val oldAbsent=if(connection==null) emptyList() else legacy.filter { invoice ->
                            try { SandboxReset.legacyAbsent(connection,invoice) }
                            catch(e: CancellationException) { throw e }
                            catch(_: Exception) { false }
                        }
                        checkable.filter { snapshot.isReleasedSandboxInvoice(it) || it in absent } to oldAbsent
                    }
                    DataFiles.withLock {
                        BillitInvoiceJournal.requireClear(context)
                        val latest=currentState
                        check(latest.billitApiKey==snapshot.billitApiKey&&latest.billitPartyId==snapshot.billitPartyId) {
                            "Sandbox bağlantısı değişti. Temizliği yeniden çalıştırın."
                        }
                        val work=WeekStore.load(context)
                        val expenses=ExpenseStore.load(context)
                        val next = SandboxReset.apply(latest,verified,periods,work,expenses,verifiedLegacy)
                        update(next)
                        val counts=periods.joinToString(" · ") { period ->
                            val count=next.visibleProformas.count {
                                it.year==period.year&&it.week==period.week&&requiresProforma(next,it)
                            }
                            "W${period.week}: $count proforma"
                        }
                        result="${verified.size+verifiedLegacy.size} test kaydı temizlendi. $counts."
                        val waiting=candidates.size+legacy.size-verified.size-verifiedLegacy.size
                        val issues=mutableListOf<String>()
                        if(waiting>0)issues.add("$waiting test kaydı Billit’te duruyor veya doğrulanamadı.")
                        for(period in periods){
                            val key="${period.year}-W${period.week}"
                            val plan=WeeklyFinance.plan(next,period.year,period.week,work[key].orEmpty(),
                                expenses[key].orEmpty(),includeInvoiceHistory=true)
                            issues.addAll(plan.warnings)
                            for(source in plan.sources.filter{it.customer.proformaRequired}){
                                if(next.visibleProformas.any{WeeklyFinance.samePeriod(next,it,source)})continue
                                val blocking=BillitManager.duplicateWork(next,source.label,period.year,period.week)
                                val reason=blocking?.let{"Fatura ${it.invoiceNumber}"}?:"Belge ve müşteri bağlantısını kontrol edin."
                                issues.add("W${period.week} · ${source.label} · $reason")
                            }
                        }
                        problem=issues.distinct().joinToString("\n")
                    }
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) { problem=e.message ?: "Temizlik tamamlanamadı." }
                finally { busy=false }
            }
        },{confirm=false})
}
