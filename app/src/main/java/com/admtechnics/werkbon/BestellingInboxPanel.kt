package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

/** Same cards, sheet and button dimensions as existing financial screens. */
@Composable
internal fun BestellingInboxPanel(state:AppState,enabled:Boolean,onLocalPdf:(()->Unit)?=null,onSelect:((BestellingMailMatch)->Unit)?=null) {
    val tracked=BestellingMailMatching.tracked(state)
    val ctx=LocalContext.current
    val snapshot by BestellingInbox.snapshot.collectAsState()
    val matches=remember(state,snapshot){if(tracked.isEmpty())emptyList() else BestellingMailMatching.matches(state,snapshot.candidates)}
    val scope=rememberCoroutineScope()
    var open by remember{mutableStateOf(false)}
    AdmListRow("Bestelling e-postaları",
        when{
            tracked.isEmpty()->"Müşteri bazında posta takibi kapalı"
            snapshot.busy->"Posta kontrol ediliyor…"
            snapshot.message.isNotBlank()->snapshot.message
            snapshot.configured->matches.count{it.ready}.toString()+" eşleşen aday · "+matches.size+" PDF"
            else->"Posta bağlantısı kontrol edilecek"
        },Icons.Default.Email,onClick={if(enabled)open=true})
    if(open)AdmSheet("Bestelling e-postaları",{open=false},"Ortak takip merkezi") {
        if(tracked.isEmpty()){
            FinanceNotice("Müşteri bazında posta takibi kapalı. Bu durumda e-posta adayları gösterilmez veya tarama başlatılmaz.")
            Text("Ayarlar → Müşteri firmaları bölümünden Bestelling isteyen müşteri için posta takibini açabilirsiniz. Ardından Bağlantılar → Bestelling e-postaları üzerinden bağlantıyı kontrol edin.",style=MaterialTheme.typography.bodyMedium)
        }else{
        FinanceNotice("E-posta gönderen adresi tek başına kimlik doğrulaması değildir. PDF kaynağını ve çalışma yılını kontrol edin. Fatura otomatik gönderilmez.")
        FinanceNotice(if(snapshot.alertsConfigured)"Sunucu bildirim ayarları mevcut; teslimat ayrıca doğrulanmalıdır." else "Kapalı APK bildirimi henüz yapılandırılmadı.")
        if(snapshot.message.isNotBlank())FinanceNotice(snapshot.message,true)
        if(snapshot.truncated)FinanceNotice("Son 45 günlük arama sınırına ulaşıldı; tüm postalar gösterilmiyor.",true)
        AdmAction(if(snapshot.busy)"Kontrol ediliyor…" else "Postayı yenile",{scope.launch{BestellingInbox.refresh(ctx)}},
            Modifier.fillMaxWidth(),Icons.Default.Refresh,primary=false,enabled=!snapshot.busy&&enabled)
        if(matches.isEmpty()&&!snapshot.busy)Text("Eşleşecek PDF adayı yok.",style=MaterialTheme.typography.bodyMedium)
        matches.forEach{m->
            AdmCard {
                Text(m.candidate.order?.reference?:m.candidate.source.filename,style=MaterialTheme.typography.titleSmall)
                Text(m.candidate.source.sender,style=MaterialTheme.typography.bodySmall)
                Text(m.candidate.source.receivedAt.take(10)+" · "+m.candidate.source.filename,style=MaterialTheme.typography.bodySmall)
                m.candidate.order?.let{order->FinanceAmountRow("PDF tutarı (BTW hariç)",order.amount,Icons.Default.PictureAsPdf)}
                m.proforma?.let{r->Text(r.projectName+" · "+r.year+" / W"+r.week,style=MaterialTheme.typography.bodyMedium)}
                FinanceNotice(m.reason,!m.ready)
                if(m.ready&&onSelect!=null)AdmAction("Fatura kontrolüne al",{onSelect(m);open=false},
                    Modifier.fillMaxWidth(),Icons.Default.FactCheck,enabled=enabled&&!snapshot.busy)
            }
        }
        if(onSelect==null&&matches.any{it.ready})FinanceNotice("Eşleşen siparişi Faturalar ekranından kontrol edebilirsiniz.")
        }
        onLocalPdf?.let { openPdf ->
            AdmAction("Bestelling PDF seç", { open=false;openPdf() }, icon=Icons.Default.PictureAsPdf, primary=false, enabled=enabled)
        }
    }
}
