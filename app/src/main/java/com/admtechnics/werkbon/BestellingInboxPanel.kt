package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

/** Test boundary for the existing mailbox view. The production implementation
 * always uses the private, authenticated inbox, never an alternate account. */
internal interface BestellingInboxUiPort {
    val snapshot:StateFlow<BestellingInbox.Snapshot>
    suspend fun refresh()
    suspend fun verify(expected:BestellingMailMatch):BestellingMailMatch
}
@Composable
internal fun rememberBestellingInboxUiPort():BestellingInboxUiPort {
    val ctx=LocalContext.current
    return remember(ctx){
        object:BestellingInboxUiPort{
            override val snapshot=BestellingInbox.snapshot
            override suspend fun refresh()=BestellingInbox.refresh(ctx)
            override suspend fun verify(expected:BestellingMailMatch)=BestellingInbox.verifySelection(ctx,expected)
        }
    }
}
/** Same cards, sheet and button dimensions as existing financial screens. */
@Composable
internal fun BestellingInboxPanel(state:AppState,enabled:Boolean,onLocalPdf:(()->Unit)?=null,onSelect:((BestellingMailMatch)->Unit)?=null) {
    BestellingInboxPanel(state,enabled,rememberBestellingInboxUiPort(),onLocalPdf,onSelect)
}
@Composable
internal fun BestellingInboxPanel(state:AppState,enabled:Boolean,port:BestellingInboxUiPort,
    onLocalPdf:(()->Unit)?=null,onSelect:((BestellingMailMatch)->Unit)?=null) {
    val tracked=BestellingMailMatching.tracked(state)
    val snapshot by port.snapshot.collectAsState()
    val latestState by rememberUpdatedState(state)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val matches=remember(state,snapshot){if(tracked.isEmpty())emptyList() else BestellingInbox.reviewMatches(state,snapshot)}
    val scope=rememberCoroutineScope()
    var open by remember{mutableStateOf(false)}
    var verifying by remember{mutableStateOf(false)}
    var verifyError by remember{mutableStateOf("")}
    AdmListRow("Bestelling e-postaları",
        when{
            tracked.isEmpty()->"Müşteri bazında posta takibi kapalı"
            snapshot.busy->"Posta kontrol ediliyor…"
            snapshot.message.isNotBlank()->snapshot.message
            snapshot.configured->matches.count{it.ready}.toString()+" eşleşen aday · "+matches.size+" PDF"
            else->"Posta bağlantısı kontrol edilecek"
        },Icons.Default.Email,onClick={if(enabled){verifyError="";open=true}})
    if(open)AdmSheet("Bestelling e-postaları",{if(!verifying)open=false},"Ortak takip merkezi") {
        if(tracked.isEmpty()){
            FinanceNotice("Müşteri bazında posta takibi kapalı. Bu durumda e-posta adayları gösterilmez veya tarama başlatılmaz.")
            Text("Ayarlar → Müşteri firmaları bölümünden Bestelling isteyen müşteri için posta takibini açabilirsiniz. Ardından Bağlantılar → Bestelling e-postaları üzerinden bağlantıyı kontrol edin.",style=MaterialTheme.typography.bodyMedium)
        }else{
        FinanceNotice("E-posta gönderen adresi tek başına kimlik doğrulaması değildir. PDF kaynağını ve çalışma yılını kontrol edin. Fatura otomatik gönderilmez.")
        FinanceNotice(if(snapshot.alertsConfigured)"Sunucu bildirim ayarları mevcut; teslimat ayrıca doğrulanmalıdır." else "Kapalı APK bildirimi henüz yapılandırılmadı.")
        if(snapshot.message.isNotBlank())FinanceNotice(snapshot.message,true)
        if(snapshot.truncated)FinanceNotice("Son 45 günlük posta taraması sınırına ulaştı. Liste eksik olabilir; otomatik eşleşme seçimi kapalı. Manuel PDF ile kontrol edin.",true)
        if(snapshot.candidates.any{it.order==null})FinanceNotice("Bazı sipariş ekleri okunamadı. İlgili müşteri için otomatik eşleşme kapalı; PDF'yi manuel kontrol edin.",true)
        if(verifyError.isNotBlank())FinanceNotice(verifyError,true)
        if(verifying)LinearProgressIndicator(Modifier.fillMaxWidth())
        AdmAction(if(snapshot.busy)"Kontrol ediliyor…" else "Postayı yenile",{scope.launch{port.refresh()}},
            Modifier.fillMaxWidth().testTag("bestelling-refresh"),Icons.Default.Refresh,primary=false,enabled=!snapshot.busy&&!verifying&&enabled)
        if(matches.isEmpty()&&!snapshot.busy){
            Text(if(snapshot.configured&&!snapshot.truncated&&snapshot.message.isBlank())"Eşleşecek PDF adayı yok."
                else "Tam posta sonucu henüz doğrulanmadı.",style=MaterialTheme.typography.bodyMedium)
        }
        matches.forEach{m->
            AdmCard {
                Text(m.candidate.order?.reference?:m.candidate.source.filename,style=MaterialTheme.typography.titleSmall)
                Text(m.candidate.source.sender,style=MaterialTheme.typography.bodySmall)
                Text(m.candidate.source.receivedAt.take(10)+" · "+m.candidate.source.filename,style=MaterialTheme.typography.bodySmall)
                m.candidate.order?.let{order->FinanceAmountRow("PDF tutarı (BTW hariç)",order.amount,Icons.Default.PictureAsPdf)}
                m.proforma?.let{r->Text(r.projectName+" · "+r.year+" / W"+r.week,style=MaterialTheme.typography.bodyMedium)}
                FinanceNotice(m.reason,!m.ready)
                if(m.ready&&onSelect!=null)AdmAction("Fatura kontrolüne al",{
                    if(!verifying){
                        verifying=true;verifyError=""
                        scope.launch{
                            try{
                                val verified=port.verify(m)
                                check(verified==m&&latestEnabled){"Sipariş seçimi değişti. Listeyi yenileyin."}
                                val current=BestellingInbox.requireMatchingReview(latestState,port.snapshot.value,verified)
                                val select=latestOnSelect?:error("Fatura kontrolü artık açık değil.")
                                select(current);open=false
                            }catch(e:CancellationException){throw e}
                            catch(e:Exception){verifyError=e.message?:"PDF doğrulanamadı."}
                            finally{verifying=false}
                        }
                    }
                },Modifier.fillMaxWidth().testTag("bestelling-select-"+m.candidate.source.key),Icons.Default.FactCheck,enabled=enabled&&!snapshot.busy&&!verifying)
            }
        }
        if(onSelect==null&&matches.any{it.ready})FinanceNotice("Eşleşen siparişi Faturalar ekranından kontrol edebilirsiniz.")
        }
        onLocalPdf?.let { openPdf ->
            AdmAction("Bestelling PDF seç", { open=false;openPdf() }, icon=Icons.Default.PictureAsPdf, primary=false, enabled=enabled&&!verifying)
        }
    }
}
