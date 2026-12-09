package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Explicit read-only review; never releases the restore gate or modifies an expense. */
@Composable
internal fun TeamReceiptReviewPanel(session:TeamConnection,enabled:Boolean=true){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var report by remember(session){mutableStateOf<TeamReceiptReconciliation.Report?>(null)}
    var show by remember(session){mutableStateOf(false)}
    var loading by remember(session){mutableStateOf(false)}
    var error by remember(session){mutableStateOf("")}
    var page by remember(session){mutableIntStateOf(0)}
    var onlyIssues by remember(session){mutableStateOf(true)}
    val revision by ExpenseStore.changes.collectAsState()
    val correctionRevision by TeamReceiptCorrection.changes.collectAsState()
    var reviewedRevision by remember(session){mutableStateOf<Pair<Long,Long>?>(null)}
    fun compare(){
        if(loading)return
        loading=true;error="";report=null;page=0;onlyIssues=true;show=true
        scope.launch{
            try{
                val before=ExpenseStore.changes.value to TeamReceiptCorrection.changes.value
                val result=TeamReceiptReconciliation.load(ctx,session)
                check(before==(ExpenseStore.changes.value to TeamReceiptCorrection.changes.value)){
                    "Fişler karşılaştırma sırasında değişti. Listeyi tekrar yenileyin."
                }
                reviewedRevision=before
                report=result
            }catch(cancelled:CancellationException){throw cancelled}
            catch(e:Exception){error=e.message?:"Fiş karşılaştırması yapılamadı."}
            finally{loading=false}
        }
    }
    AdmAction("Telefon ve portal fişlerini karşılaştır",{compare()},icon=Icons.Default.ReceiptLong,primary=false,enabled=enabled&&!loading)
    if(show)AdmSheet("Fiş karşılaştırması",{show=false},"Salt okunur · kayıtlar değiştirilmez"){
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())FinanceNotice(error,true)
        report?.let{data->
            val stale=reviewedRevision!=(revision to correctionRevision)
            if(stale)FinanceNotice("Yerel kayıtlar değişti. Güncel sonucu görmek için yeniden karşılaştırın.",true)
            if(data.pendingLocal)FinanceNotice("Telefonda bekleyen fiş düzeltmesi var. İşlem günlüğü ayrıca korunur.",true)
            AdmCard{
                Text("Eşleşen: ${data.matched}  ·  Fark / kontrol: ${data.issues.size}",style=MaterialTheme.typography.titleSmall)
                Text("Portalda bekleyen: ${data.waiting} · İptal edilmiş: ${data.cancelled} · Yerel fiş: ${data.manualCount}",style=MaterialTheme.typography.bodySmall)
                Text("Eski kaynak kimliği, eksik fotoğraf veya proje eşleşmesi otomatik onarılmaz. Bu kontrol genel eşitleme izni değildir.",style=MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                AdmAction("Farklar",{onlyIssues=true;page=0},Modifier.weight(1f),primary=onlyIssues)
                AdmAction("Tümü",{onlyIssues=false;page=0},Modifier.weight(1f),primary=!onlyIssues)
            }
            val findings=if(onlyIssues)data.issues else data.findings
            val pageSize=20
            val last=((findings.size-1).coerceAtLeast(0))/pageSize
            val index=page.coerceIn(0,last)
            if(findings.isEmpty())AdmEmpty(if(onlyIssues)"Fark bulunmadı" else "Portal fişi yok","Bu sonuç yalnız karşılaştırılan fiş kayıtlarını kapsar.",Icons.Default.ReceiptLong)
            else{
                findings.drop(index*pageSize).take(pageSize).forEach{finding->
                    AdmCard{
                        Text(finding.kind.label,style=MaterialTheme.typography.titleSmall,
                            color=if(finding.kind.issue)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        finding.local?.let{Text("Telefon: $it",style=MaterialTheme.typography.bodySmall)}
                        finding.remote?.let{Text("Portal: $it",style=MaterialTheme.typography.bodySmall)}
                        Text(finding.detail,style=MaterialTheme.typography.bodySmall)
                    }
                }
                if(last>0)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    AdmAction("Önceki",{page=index-1},Modifier.weight(1f),primary=false,enabled=index>0)
                    AdmAction("${index+1}/${last+1} · Sonraki",{page=index+1},Modifier.weight(1f),primary=false,enabled=index<last)
                }
            }
        }
        AdmAction("Yeniden karşılaştır",{compare()},icon=Icons.Default.Sync,primary=false,enabled=!loading)
    }
}
