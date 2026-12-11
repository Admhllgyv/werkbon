package com.admtechnics.werkbon

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class DashboardOrders(val pending:List<PendingBestelling>,val readyMail:List<BestellingMailMatch>)

@Composable
internal fun rememberDashboardOrders(state:AppState):DashboardOrders? {
    val context=LocalContext.current
    val workRevision by WeekStore.changes.collectAsState()
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val mail by BestellingInbox.snapshot.collectAsState()
    var result by remember(context,state,workRevision,expenseRevision,mail){mutableStateOf<DashboardOrders?>(null)}
    LaunchedEffect(context,state,workRevision,expenseRevision,mail){
        result=withContext(Dispatchers.IO){
            val matching=BestellingInbox.reviewMatches(state,mail)
            val readyMail=matching.filter{it.ready&&it.proforma?.reference.isNullOrBlank()}
            if(state.customers.none{it.workflow.bestellingRequired})return@withContext DashboardOrders(emptyList(),readyMail)
            val work=WeekStore.load(context)
            val costs=ExpenseStore.load(context)
            val sources=work.flatMap{(key,rows)->
                coroutineContext.ensureActive()
                val year=key.substringBefore("-W").toIntOrNull()?:return@flatMap emptyList()
                val week=key.substringAfter("-W").toIntOrNull()?:return@flatMap emptyList()
                if(year !in 1900..9999||week !in 1..LocalDate.of(year,12,28).get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR))
                    return@flatMap emptyList()
                WeeklyFinance.plan(state,year,week,rows,costs[key].orEmpty(),includeInvoiceHistory=true).sources
            }
            DashboardOrders(WeeklyInvoiceDrafts.pendingOrders(state,WeeklyFinance.Plan(sources,emptyList()),mail,matching),readyMail)
        }
    }
    return result
}

@Composable
internal fun AdmHeroMetric(label:String,value:String,modifier:Modifier=Modifier){
    Column(modifier,verticalArrangement=Arrangement.spacedBy(3.dp)){
        Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.inverseOnSurface.copy(alpha=.8f))
        Text(value,style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.inverseOnSurface,fontWeight=FontWeight.Bold)
    }
}

@Composable
internal fun DashboardScreen(state:AppState,navigate:(Int)->Unit,quick:(String,Int)->Unit={_,_->navigate(0)},onChange:(AppState)->Unit={},orders:DashboardOrders?=null){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val backup by remember(ctx){BackupManager.observe(ctx)}.collectAsState()
    val sync by TeamForegroundSync.status.collectAsState()
    var year by rememberSaveable{mutableStateOf(WeekNav.year)}
    var week by rememberSaveable{mutableStateOf(WeekNav.week)}
    val workRevision by WeekStore.changes.collectAsState()
    val entries=remember(year,week,workRevision){WeekStore.load(ctx)["$year-W$week"].orEmpty()}
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val costs=remember(year,week,expenseRevision){ExpenseStore.load(ctx)["$year-W$week"].orEmpty()}
    val start=mondayOf(year,week)
    val work=reportWork(mapOf("$year-W$week" to entries))
    val finance=periodFinance(state,work,start,start.plusDays(6))
    val labels=(entries.map{it.project}+costs.map{it.project}).map{WeeklyFinance.projectLabel(state,it)}.distinct()
    val docs=remember(year,week,state,workRevision){DocumentStore.load(ctx).filter{it.year==year&&it.week==week}}
    val pros=state.visibleProformas.filter{it.year==year&&it.week==week}
    val invs=state.visibleInvoices.filter{it.workYear==year&&it.workWeek==week}
    val approvals=orders?.pending.orEmpty().filterNot{it.decision.closed}
    val closedOrders=orders?.pending.orEmpty().filter{it.decision.closed}
    val readyMail=orders?.readyMail.orEmpty()
    var documentProject by rememberSaveable{mutableStateOf<String?>(null)}
    var sheet by remember{mutableStateOf("")}
    var activePdf by remember{mutableStateOf<File?>(null)}
    var pdfBusy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    fun chooseWeek(y:Int,w:Int){year=y;week=w;WeekNav.year=y;WeekNav.week=w}
    fun go(page:Int){WeekNav.year=year;WeekNav.week=week;sheet="";navigate(page)}
    fun goQuick(action:String,day:Int=0){WeekNav.year=year;WeekNav.week=week;sheet="";quick(action,day)}
    fun generate(label:String){
        if(pdfBusy)return
        pdfBusy=true;message=""
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){WerkbonDocumentGeneration.create(ctx,label,year,week)}
                sheet="";activePdf=result.first
                if(result.second!=null)Toast.makeText(ctx,result.second,Toast.LENGTH_LONG).show()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){message=e.message?:"PDF oluşturulamadı."}
            finally{pdfBusy=false}
        }
    }
    AdmScreen{
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
            AdmAction("Timewax",{goQuick("timewax")},Modifier.weight(1f),Icons.Default.CalendarToday,primary=false)
            AdmAction("Ekip portalı",{sheet="portal"},Modifier.weight(1f),Icons.Default.Language,primary=false)
        }
        AdmWeekPicker(year,week,::chooseWeek)
        AdmSummaryBand(expandToContent=true){
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Haftalık durum",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.inverseOnSurface)
                Text(hoursText(finance.hours)+" saat",fontSize=28.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.inverseOnSurface)
                Text(entries.map{it.project}.distinct().size.toString()+" proje · "+entries.map{it.worker}.distinct().size+" çalışan",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.inverseOnSurface)
                HorizontalDivider(color=MaterialTheme.colorScheme.inverseOnSurface.copy(alpha=.18f))
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    AdmHeroMetric("İşçilik cirosu",money(finance.revenue),Modifier.weight(1f))
                    AdmHeroMetric("ADM'ye kalan",if(finance.complete)money(finance.left) else "—",Modifier.weight(1f))
                }
                Text("Tanımlı net ödemeler sonrası · Diğer giderler hariç",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.inverseOnSurface.copy(alpha=.8f))
            }
        }
        if(!finance.complete)FinanceNotice("Eksik proje veya ücret eşleşmesi var; kalan tutar hesaplanamadı.",true)
        if(backup.localError.isNotBlank()||backup.externalError.isNotBlank())AdmCard(padding=0.dp){
            AdmListRow("Yedeklemeyi kontrol edin","Ayarlar → Yedekleme",Icons.Default.Backup,onClick={go(6)})
        }
        if(message.isNotBlank())FinanceNotice(message,true)
        AdmCard{
            AdmSection("Haftalık çalışma dağılımı")
            AdmBarChart(listOf("Pzt","Sal","Çar","Per","Cum","Cmt","Paz"),(0..6).map{d->entries.filter{it.day==d}.sumOf{it.hours()}})
        }
        AdmSection("Hızlı işlemler",Icons.Default.Assignment)
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
            HomeTile("Bekleyen onaylar",Icons.Default.TaskAlt,Modifier.weight(1f),orders?.let{(approvals.size+sync.waiting).toString()}){sheet="approvals"}
            HomeTile("Çalışma ekle",Icons.Default.Add,Modifier.weight(1f)){sheet="work"}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
            HomeTile("Fiş ekle",Icons.Default.ReceiptLong,Modifier.weight(1f)){sheet="receipt"}
            HomeTile("Werkbon PDF",Icons.Default.PictureAsPdf,Modifier.weight(1f),labels.size.toString()){documentProject=null;sheet="pdf"}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
            HomeTile("Proformalar",Icons.Default.Description,Modifier.weight(1f),pros.size.toString()){documentProject=null;sheet="pro"}
            HomeTile("Faturalar",Icons.Default.ReceiptLong,Modifier.weight(1f),invs.size.toString()){documentProject=null;sheet="inv"}
        }
        AdmSection("Haftanın belgeleri",Icons.Default.Description)
        AdmCard(padding=0.dp){
            if(labels.isEmpty()&&pros.isEmpty()&&invs.isEmpty())AdmEmpty("Belge yok","Bu haftanın belgeleri burada görünür.",Icons.Default.Description)
            labels.forEach{label->
                AdmListRow(label,"Werkbon · "+if(docs.any{it.type==DocumentType.WERKBON&&WeeklyFinance.projectLabel(state,it.projectLabel)==label})"PDF arşivde" else "Oluşturulabilir",Icons.Default.PictureAsPdf,onClick={documentProject=label;sheet="pdf"})
                AdmDivider()
            }
            pros.forEach{p->AdmListRow(p.projectName,proformaDocumentLabel(state,p)+" · "+money(p.subtotal),Icons.Default.Description,onClick={documentProject=WeeklyFinance.projectLabel(state,p.projectName);sheet="pro"});AdmDivider()}
            invs.forEach{i->AdmListRow(i.projectName,i.invoiceNumber+" · "+money(i.amount),Icons.Default.ReceiptLong,onClick={documentProject=WeeklyFinance.projectLabel(state,i.projectName);sheet="inv"});AdmDivider()}
        }
        Text("Bekleyen onaylar tüm dönemleri kapsar. Diğer hızlı işlemler seçili haftaya aittir.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if(sheet=="portal"){
        val portal=remember(ctx){runCatching{TeamCredentials.load(ctx)?.url?.let{Uri.parse(TeamApi.normalizeUrl(it))}}.getOrNull()}
        var portalError by remember { mutableStateOf("") }
        AdmSheet("Ekip sayfası",{sheet=""},portal?.host){
            AdmCard {
                AdmSection("Portal bağlantısı",Icons.Default.Language)
                Text(if(portal==null)"Ekip portalı henüz bağlı değil." else "Çalışan portalını tarayıcıda açın.",style=MaterialTheme.typography.bodyMedium)
            }
            if(portal==null) AdmAction("Portal bağlantısını kur",{goQuick("portal-settings")},icon=Icons.Default.Link)
            else AdmAction("Portalı aç",{
                runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW,portal))}
                    .onSuccess{sheet=""}.onFailure{portalError="Ekip portalı açılamadı."}
            },icon=Icons.Default.Language)
            if(portalError.isNotBlank()) FinanceNotice(portalError,true)
        }
    }else if(sheet.isNotBlank())AdmSheet(when(sheet){"approvals"->"Bekleyen onaylar";"work"->"Çalışma ekle";"receipt"->"Fiş ekle";"pdf"->"Werkbon PDF";"pro"->"Proformalar";else->"Faturalar"},
        {if(!pdfBusy)sheet=""},if(sheet=="approvals")"Tüm dönemler" else if(sheet in setOf("pdf","pro","inv")&&documentProject!=null)documentProject.orEmpty() else "$year · Hafta $week"){
        when(sheet){
            "work","receipt"->{
                val action=sheet
                (0..6).forEach{d->AdmListRow(dayTr[d],start.plusDays(d.toLong()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")),Icons.Default.CalendarToday,onClick={goQuick(action,d)})}
            }
            "approvals"->{
                if(orders==null)Text("Bekleyen kayıtlar yükleniyor…")
                else if(approvals.isEmpty()&&sync.waiting==0)AdmEmpty("Yerel onay kaydı yok","Sunucu kayıtlarını ilgili ekip bölümünden kontrol edin.",Icons.Default.TaskAlt)
                approvals.forEach{r->
                    PendingBestellingRow(r,onOpen={chooseWeek(r.source.year,r.source.week);go(5)}){note,closed->
                        onChange(WeeklyInvoiceDrafts.changePending(state,r,note,closed))
                    }
                }
                if(closedOrders.isNotEmpty()){
                    AdmSection("Kapatılan Bestelling kayıtları",Icons.Default.History)
                    closedOrders.forEach{r->PendingBestellingRow(r){note,closed->onChange(WeeklyInvoiceDrafts.changePending(state,r,note,closed))}}
                }
                if(readyMail.isNotEmpty())AdmListRow("Bestelling e-postaları",readyMail.size.toString()+" eşleşen aday · kaynak kontrolü",Icons.Default.Mail,onClick={go(5)})
                AdmListRow("Gelen ekip kayıtları",if(sync.checkedAt>0L)sync.waiting.toString()+" eşleşme bekliyor" else "Sunucu bağlantısı kontrol edilmeli",Icons.Default.Groups,onClick={goQuick("pending")})
                AdmListRow("İzin talepleri","Sunucu kayıtlarını incele",Icons.Default.CalendarMonth,onClick={goQuick("leave")})
                AdmListRow("İmzalar","İmza durumunu incele",Icons.Default.FactCheck,onClick={goQuick("signatures")})
                AdmListRow("Düzeltme ve iptal","Çalışan taleplerini incele",Icons.Default.History,onClick={goQuick("corrections")})
                if(sync.message.isNotBlank())FinanceNotice(sync.message,true)
                Text("Sayaç yalnız doğrulanmış yerel belge ve son eşleşme uyarılarını içerir; bağlantısı olmayan kategoriler sıfır sayılmaz.",style=MaterialTheme.typography.bodySmall)
            }
            "pdf"->{
                if(pdfBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(message.isNotBlank())FinanceNotice(message,true)
                if(labels.isEmpty())AdmEmpty("Çalışma yok","Bu haftaya çalışma veya fiş ekleyin.",Icons.Default.PictureAsPdf)
                labels.filter{documentProject==null||it==documentProject}.forEach{label->
                    AdmCard{
                        AdmListRow(label,"Werkbon",Icons.Default.PictureAsPdf)
                        val original=docs.filter{it.type==DocumentType.WERKBON&&WeeklyFinance.projectLabel(state,it.projectLabel)==label}.maxByOrNull{it.createdAt}
                        if(original!=null)AdmAction("Orijinal PDF",{val file=DocumentStore.file(ctx,original);if(file!=null){sheet="";activePdf=file}else message="Orijinal PDF doğrulanamadı."},icon=Icons.Default.PictureAsPdf,primary=false,enabled=!pdfBusy)
                        AdmAction("Güncel PDF oluştur",{generate(label)},icon=Icons.Default.Add,enabled=!pdfBusy)
                    }
                }
            }
            "pro"->{
                pros.filter{documentProject==null||WeeklyFinance.projectLabel(state,it.projectName)==documentProject}.forEach{p->AdmListRow(p.projectName,proformaDocumentLabel(state,p)+" · "+money(p.subtotal),Icons.Default.Description,onClick={
                    val file=originalProformaPdf(ctx,p)
                    if(file!=null){sheet="";activePdf=file}else go(4)
                })}
                AdmAction("Proformaları aç",{go(4)},icon=Icons.Default.Description)
            }
            "inv"->{
                invs.filter{documentProject==null||WeeklyFinance.projectLabel(state,it.projectName)==documentProject}.forEach{i->AdmListRow(i.invoiceNumber,i.projectName+" · "+money(i.amount),Icons.Default.ReceiptLong,onClick={go(5)})}
                AdmAction("Faturaları aç",{go(5)},icon=Icons.Default.ReceiptLong)
            }
        }
    }
    activePdf?.let{PdfActionDialog(it){activePdf=null}}
}

@Composable
private fun HomeTile(title:String,icon:ImageVector,modifier:Modifier=Modifier,count:String?=null,onClick:()->Unit){
    Surface(onClick=onClick,modifier=modifier.heightIn(min=78.dp),shape=RoundedCornerShape(13.dp),
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),color=MaterialTheme.colorScheme.surface){
        Column(Modifier.padding(11.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                Icon(icon,null,Modifier.size(24.dp),tint=MaterialTheme.colorScheme.primary)
                if(count!=null)Text(count,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleMedium)
            }
            Text(title,style=MaterialTheme.typography.labelLarge)
        }
    }
}
