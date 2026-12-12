package com.admtechnics.werkbon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SandboxInvoiceReleaseAction(
    state: AppState, invoice: SentInvoice, onChange: (AppState) -> Unit, onReleased: () -> Unit = {}
) {
    if (state.isReleasedSandboxInvoice(invoice)) {
        Text("Billit Sandbox’ta kaldırıldığı doğrulandı. Bu test faturası artık çalışma dönemini kilitlemiyor.",
            style = MaterialTheme.typography.bodySmall)
        return
    }
    if (!SandboxInvoiceWithdrawal.available(state, invoice)) return

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentState by rememberUpdatedState(state)
    val update by rememberUpdatedState(onChange)
    var busy by remember(invoice) { mutableStateOf(false) }
    var issue by remember(invoice) { mutableStateOf("") }
    if (issue.isNotBlank()) FinanceNotice(issue, true)
    AdmAction(if (busy) "Sandbox kontrol ediliyor…" else "Sandbox kaydını doğrula ve saatleri aç", {
        val snapshot = currentState
        busy = true
        issue = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val connection = BillitInvoiceTransport.credentials(ctx, snapshot, InvoiceEnvironment.SANDBOX)
                    SandboxInvoiceWithdrawal.verifyAbsent(connection, snapshot, invoice)
                }
                DataFiles.withLock {
                    BillitInvoiceJournal.requireClear(ctx)
                    val current = currentState
                    check(current.billitApiKey == snapshot.billitApiKey && current.billitPartyId == snapshot.billitPartyId) {
                        "Sandbox bağlantısı değişti. Tekrar deneyin."
                    }
                    update(SandboxInvoiceWithdrawal.release(current, invoice))
                }
                onReleased()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                issue = e.message ?: "Sandbox kaydı doğrulanamadı."
            } finally {
                busy = false
            }
        }
    }, icon = Icons.Default.LockOpen, primary = false, enabled = !busy)
}
