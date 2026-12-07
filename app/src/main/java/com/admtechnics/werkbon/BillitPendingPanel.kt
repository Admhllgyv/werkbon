package com.admtechnics.werkbon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.fillMaxWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BillitPendingPanel(p:PendingBillitInvoice,otherBusy:Boolean,onChange:(AppState)->Unit){
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    var checking by remember(p){mutableStateOf(false)}
    var message by remember(p){mutableStateOf("")}
    var missing by remember(p){mutableStateOf(false)}
    var confirm by remember(p){mutableStateOf(false)}
    val latestOnChange by rememberUpdatedState(onChange)
    fun checkRemote(release:Boolean){
        if(checking||otherBusy)return
        scope.launch{
            checking=true;message="";missing=false
            var acquired=false
            try{
                TeamCorrectionSync.beginInvoiceRecovery(ctx);acquired=true
                check(BillitInvoiceJournal.read(ctx)==p)
                val result=withContext(Dispatchers.IO){
                    val connection=BillitInvoiceTransport.connection(ctx,Store.load(ctx),p)
                    BillitInvoiceTransport.find(connection,p)
                }
                if(result!=null){
                    val state=BillitInvoiceJournal.complete(ctx,p,result)
                    latestOnChange(state)
                }else if(release){
                    BillitInvoiceJournal.releaseMissingSandbox(ctx,p)
                }else{
                    missing=true
                    message="Bu kimlik, fatura numarası ve tam referansla kayıt bulunamadı. Billit hesabını ayrıca kontrol edin. Otomatik tekrar gönderilmeyecek."
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){message="Sonuç doğrulanamadı veya başka bir kayıtla çelişiyor. İşlem korunuyor; doğru Billit hesabını ve bağlantıyı kontrol edin."}
            finally{if(acquired)TeamCorrectionSync.endInvoice();checking=false}
        }
    }
    AdmCard{
        AdmSection("Yarım kalan Billit işlemi",Icons.Default.Shield)
        Text(p.invoice.invoiceNumber+" · "+p.invoice.customerName,style=MaterialTheme.typography.titleSmall)
        Text(p.invoice.projectName+" · "+p.invoice.workYear+" / W"+p.invoice.workWeek,style=MaterialTheme.typography.bodySmall)
        FinanceAmountRow("Fatura toplamı",p.invoice.amount,strong=true)
        Text(invoiceEnvironmentLabel(p.invoice.environment)+" · Party ID "+p.partyId,style=MaterialTheme.typography.bodySmall)
        if(p.orderId>0)Text("Billit belge ID: "+p.orderId,style=MaterialTheme.typography.bodySmall)
        FinanceNotice("Sonuç doğrulanmadan yeni fatura gönderilemez. Bu kontrol müşteriye hiçbir belge göndermez.",true)
        if(checking||otherBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall)
        AdmAction("Billit'te kontrol et",{checkRemote(false)},Modifier.fillMaxWidth(),Icons.Default.Search,enabled=!checking&&!otherBusy)
        if(missing&&p.orderId==0L&&p.invoice.environment==InvoiceEnvironment.SANDBOX)
            AdmAction("Test kaydının olmadığını doğruladım",{confirm=true},Modifier.fillMaxWidth(),primary=false,enabled=!checking&&!otherBusy)
    }
    if(confirm)AdmConfirm("Test işlemini serbest bırak",
        "Yalnız sandbox hesabında fatura ve sipariş referansının bulunmadığını Billit'te kontrol ettiyseniz devam edin. Sistem yeniden sorgular; bir belge bulunduğunda onu kurtarır. Hiçbir otomatik POST yapılmaz.",
        "Yeniden kontrol et",{confirm=false;checkRemote(true)},{confirm=false})
}
