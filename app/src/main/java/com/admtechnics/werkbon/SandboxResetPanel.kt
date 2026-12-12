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

    fun apply(state: AppState, verified: List<SentInvoice>, periods: List<Period>,
              work: Map<String,List<WorkEntry>>, expenses: Map<String,List<Expense>>): AppState {
        require(verified.all { SandboxInvoiceWithdrawal.canVerify(state,it) }) {
            "Test faturası listesi değişti. Temizliği yeniden çalıştırın."
        }
        val cleared = verified.map { it.invoiceNumber }.toSet()
        var next = state.copy(
            releasedSandboxInvoices = state.releasedSandboxInvoices + cleared,
            clearedSandboxInvoices = state.clearedSandboxInvoices + cleared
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

    AdmCard {
        AdmSection("Test faturalarını toplu temizle", Icons.Default.Refresh)
        Text("Billit Sandbox’ta kaldırıldığı doğrulanan faturalar APK geçmişinden çıkarılır. Seçilen hafta ile önceki haftanın proformaları kayıtlı saat ve fişlerden hazırlanır.")
        AdmWeekPicker(year, week) { y,w -> if (!busy) { year = y; week = w } }
        if (busy) LinearProgressIndicator()
        if (result.isNotBlank()) FinanceNotice(result)
        if (problem.isNotBlank()) FinanceNotice(problem,true)
        AdmAction("Temizle ve iki haftayı hazırla", { confirm=true }, icon=Icons.Default.Refresh, enabled=!busy)
    }
    if (confirm) AdmConfirm("Test faturalarını temizle",
        "Yalnız doğrulanan test faturaları temizlenir. Canlı faturalar, çalışma saatleri, fişler ve orijinal PDF dosyaları korunur.",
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
                    val verified = withContext(Dispatchers.IO) {
                        val checkable = candidates.filter { SandboxInvoiceWithdrawal.canVerify(snapshot,it) }
                        val pending = checkable.filterNot { snapshot.isReleasedSandboxInvoice(it) }
                        val connection = if(pending.isEmpty()) null else runCatching {
                            BillitInvoiceTransport.credentials(context,snapshot,InvoiceEnvironment.SANDBOX)
                        }.getOrNull()
                        val absent = if(connection==null) emptyList() else pending.filter { invoice ->
                            try { SandboxInvoiceWithdrawal.isAbsent(connection,snapshot,invoice) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { false }
                        }
                        checkable.filter { snapshot.isReleasedSandboxInvoice(it) || it in absent }
                    }
                    DataFiles.withLock {
                        BillitInvoiceJournal.requireClear(context)
                        val latest=currentState
                        check(latest.billitApiKey==snapshot.billitApiKey&&latest.billitPartyId==snapshot.billitPartyId) {
                            "Sandbox bağlantısı değişti. Temizliği yeniden çalıştırın."
                        }
                        val next = SandboxReset.apply(latest,verified,periods,WeekStore.load(context),ExpenseStore.load(context))
                        update(next)
                        val counts=periods.joinToString(" · ") { period ->
                            val count=next.visibleProformas.count {
                                it.year==period.year&&it.week==period.week&&requiresProforma(next,it)
                            }
                            "W${period.week}: $count proforma"
                        }
                        result="${verified.size} test kaydı temizlendi. $counts."
                        val waiting=candidates.size-verified.size
                        if(waiting>0)problem="$waiting test kaydı Billit’te duruyor veya doğrulanamadı. Bu kayıtlar korundu."
                    }
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) { problem=e.message ?: "Temizlik tamamlanamadı." }
                finally { busy=false }
            }
        },{confirm=false})
}
