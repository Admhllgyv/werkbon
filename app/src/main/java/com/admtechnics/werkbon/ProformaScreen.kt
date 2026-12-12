package com.admtechnics.werkbon

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

@Composable
internal fun ProformaScreen(
    state: AppState,
    onChange: (AppState) -> Unit,
    title: String,
    onOrderPdf: (() -> Unit)? = null,
    writePdf: ((AdmPdfPages, File) -> Unit)? = null,
    onProjects: (() -> Unit)? = null,
    manualProject: String? = null,
    onManualHandled: () -> Unit = {}
) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var generatingPdf by remember{mutableStateOf(false)}
    var year by rememberSaveable{mutableStateOf(WeekNav.year)}
    var week by rememberSaveable{mutableStateOf(WeekNav.week)}
    val weekKey=year.toString()+"-W"+week
    val workRevision by WeekStore.changes.collectAsState()
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val billitRevision by BillitInvoiceJournal.changes.collectAsState()
    val rows=remember(workRevision,weekKey){WeekStore.load(ctx)[weekKey].orEmpty()}
    val costs=remember(expenseRevision,weekKey){ExpenseStore.load(ctx)[weekKey].orEmpty()}
    val plan=remember(state,rows,costs,year,week){WeeklyFinance.plan(state,year,week,rows,costs)}
    var manualPdfId by rememberSaveable{mutableStateOf("")}
    var selected by rememberSaveable{mutableStateOf("")}
    var editing by rememberSaveable{mutableStateOf("")}
    var deleting by rememberSaveable{mutableStateOf("")}
    var editNote by rememberSaveable{mutableStateOf("")}
    var vatChoice by rememberSaveable{mutableStateOf("")}
    var activePdf by remember{mutableStateOf<File?>(null)}
    var pdfRecord by remember{mutableStateOf<Proforma?>(null)}
    var notice by remember{mutableStateOf("")}
    var failed by remember{mutableStateOf(false)}
    var warnings by remember{mutableStateOf(emptyList<String>())}
    val latestState by rememberUpdatedState(state)
    val latestOnChange by rememberUpdatedState(onChange)
    fun currentPlan(current:AppState)=WeeklyFinance.plan(current,year,week,
        WeekStore.load(ctx)[weekKey].orEmpty(),ExpenseStore.load(ctx)[weekKey].orEmpty())
    fun mutate(action:(AppState,WeeklyFinance.Plan)->AppState):Boolean=try{
        DataFiles.withLock{
            TeamCorrectionSync.requireLocalDraftStable(ctx)
            BillitInvoiceJournal.requireClear(ctx)
            val current=latestState
            val next=action(current,currentPlan(current))
            if(next!=current)latestOnChange(next)
        }
        failed=false;true
    }catch(e:Exception){notice=e.message?:"Belge güncellenemedi.";failed=true;false}
    fun sync(force:Boolean=false):Boolean =
        mutate{current,source->
            val result=if(force)WeeklyFinance.refresh(current,source) else WeeklyFinance.reconcile(current,source)
            warnings=result.warnings;result.state
        }
    LaunchedEffect(state,workRevision,expenseRevision,billitRevision,weekKey){
        if(manualProject==null)sync()
    }
    LaunchedEffect(manualProject){
        val label=manualProject?:return@LaunchedEffect
        var opened=""
        val ok=mutate{current,p->
            val source=p.sources.singleOrNull{it.label==WeeklyFinance.projectLabel(current,label)}
                ?:error("Bu projeye ait güncel proforma kaynağı bulunamadı. "+p.warnings.firstOrNull{it.startsWith(label)}.orEmpty())
            require(source.customer.proformaRequired){"Bu müşteri doğrudan fatura akışını kullanıyor."}
            val result=WeeklyFinance.refresh(current,WeeklyFinance.Plan(listOf(source),emptyList()))
            val record=result.state.visibleProformas.singleOrNull{WeeklyFinance.samePeriod(result.state,it,source)}
                ?:error(result.warnings.firstOrNull()?:"Proforma hazırlanamadı.")
            if(record.canEditLocally()&&record.autoSource.isBlank()){
                val vat=record.vatRate.takeIf{record.customerVat.isNotBlank()&&proformaMatchesCustomer(record,source.customer)}
                val refreshed=source.proforma(record.id,record.date,record.note,vat)
                opened=refreshed.id
                return@mutate result.state.copy(proformas=result.state.proformas.map{if(it.id==record.id)refreshed else it})
            }
            check(WeeklyFinance.sourceFor(result.state,p,record)?.fingerprint==record.autoFingerprint){
                result.warnings.firstOrNull()?:"Bu proforma güncel saatlerle eşleşmiyor."
            }
            opened=record.id
            result.state
        }
        if(ok){manualPdfId=opened;selected=opened}
        onManualHandled()
    }
    fun startEdit(record:Proforma){
        selected="";editing=record.id;editNote=record.note
        val source=WeeklyFinance.sourceForEdit(state,plan,record)
        vatChoice=record.vatRate?.takeIf{source!=null&&proformaMatchesCustomer(record,source.customer)}?.let{"%"+it.toInt()}.orEmpty()
    }
    fun openPdf(record:Proforma,verifiedOriginal:File?=null){
        if(record.canEditLocally()&&record.autoSource.isNotBlank()){
            val source=WeeklyFinance.sourceFor(state,plan,record)
            if(source==null||source.fingerprint!=record.autoFingerprint){
                notice="Güncel Werkbon ile belge eşleşmiyor. Önce haftayı yenileyin.";failed=true;return
            }
        }
        val original=verifiedOriginal
        if(original!=null){selected="";pdfRecord=record;activePdf=original;return}
        if(!record.canEditLocally()){notice="Bu belgenin orijinal PDF dosyası bulunamadı.";failed=true;return}
        if(record.vatRate==null||record.autoSource.isBlank()){startEdit(record);return}
        if(generatingPdf)return
        val current=latestState
        val source=WeeklyFinance.sourceFor(current,plan,record)?:return
        val vat=record.vatRate?:return
        val tax=r2(source.subtotal*vat/100.0)
        generatingPdf=true
        scope.launch{
            try{
                val snapshot=withContext(Dispatchers.IO){
                    val file=createProformaPdfFile(ctx,current,source.label,source.year,source.week,source.hours,source.rate,
                        r2(source.hours*source.rate),source.expenses,source.subtotal,vat,tax,r2(source.subtotal+tax),record.note,writePdf)
                    try{
                        val archive=DocumentStore.record(ctx,DocumentType.PROFORMA,source.project.code,source.label,
                            source.year,source.week,file,record.id)
                        archive to (DocumentStore.file(ctx,archive)?:error("PDF doğrulanamadı."))
                    }finally{file.delete()}
                }
                if(selected!=record.id||year!=source.year||week!=source.week)return@launch
                val updated=record.copy(pdfId=snapshot.first.id)
                val saved=mutate{fresh,sourcePlan->
                    check(fresh.proformas.singleOrNull{it.id==record.id}==record&&record.canEditLocally()&&
                        WeeklyFinance.sourceFor(fresh,sourcePlan,record)==source){"Belge değişti; yeniden açın."}
                    fresh.copy(proformas=fresh.proformas.map{if(it.id==record.id)updated else it})
                }
                if(saved){selected="";pdfRecord=updated;activePdf=snapshot.second}
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){notice=e.message?:"PDF oluşturulamadı.";failed=true}
            finally{generatingPdf=false}
        }
    }
    fun status(record:Proforma,source:WeeklyFinance.Source?):String = when {
        record.invoiceNumber.isNotBlank() -> "Faturalandı"
        !requiresProforma(state,record) -> proformaStatusLabel(state,record)
        record.autoSource.isNotBlank()&&record.autoFingerprint!=source?.fingerprint -> "Werkbon değişti · kontrol gerekli"
        record.canEditLocally()&&source==null -> "Kaynak kontrolü gerekli"
        record.canEditLocally()&&record.vatRate==null&&record.autoSource.isNotBlank() -> "Hazır taslak · BTW seçilecek"
        else -> proformaStatusLabel(state,record)
    }
    val records=state.visibleProformas.filter{it.year==year&&it.week==week}.sortedBy{it.projectName}
    AdmScreen{
        AdmWeekPicker(year,week){y,w->year=y;week=w;WeekNav.year=y;WeekNav.week=w;selected="";editing="";manualPdfId="";notice=""}
        AdmCard{
            AdmSection("Haftanın proformaları",Icons.Default.Description)
            Text("Werkbon saatleri ve fişlerinden otomatik hazırlanan taslaklar. Gönderilmiş belgeler değişmez.",style=MaterialTheme.typography.bodySmall)
            AdmAction("Yenile",{if(sync(true))notice=if(plan.sources.any{it.customer.proformaRequired})"Haftanın proformaları kontrol edildi." else "Bu hafta yeni proforma kaynağı bulunamadı."},icon=Icons.Default.Refresh,primary=false)
            if(plan.sources.any{source->WeeklyFinance.keys(state,source).any{it in state.suppressedProformas}})
                Text("Silinen taslaklar otomatik geri gelmez. Yenile ile tekrar hazırlanabilir.",style=MaterialTheme.typography.bodySmall)
            val direct=plan.sources.count{!it.customer.proformaRequired}
            if(direct>0)Text(direct.toString()+" proje proforma istemiyor; doğrudan fatura akışını kullanın.",style=MaterialTheme.typography.bodySmall)
        }
        if(notice.isNotBlank())FinanceNotice(notice,failed)
        warnings.distinct().forEach{FinanceNotice(it,true)}
        if(records.isEmpty())AdmEmpty("Bu hafta proforma yok","Proforma isteyen müşterilerin çalışma kayıtları burada otomatik hazırlanır.",Icons.Default.Description)
        else AdmCard(padding=0.dp){
            records.forEachIndexed{index,record->
                if(index>0)AdmDivider()
                val source=WeeklyFinance.sourceFor(state,plan,record)
                AdmListRow(record.projectName,customerForProject(state,record.projectName)?.name.orEmpty()+" · "+status(record,source),
                    Icons.Default.PictureAsPdf,trailing={FinanceTrailing(record.subtotal)},onClick={selected=record.id})
            }
        }
    }
    state.proformas.singleOrNull{it.id==selected}?.let{record->
        val source=WeeklyFinance.sourceFor(state,plan,record)
        var original by remember(record){mutableStateOf<File?>(null)}
        var checkingOriginal by remember(record){mutableStateOf(true)}
        LaunchedEffect(record){
            original=withContext(Dispatchers.IO){runCatching{originalProformaPdf(ctx,record)}.getOrNull()}
            checkingOriginal=false
        }
        LaunchedEffect(record,checkingOriginal,manualPdfId){
            if(manualPdfId==record.id&&!checkingOriginal){
                if(record.vatRate!=null||!record.canEditLocally()||original!=null)manualPdfId=""
                openPdf(record,original)
            }
        }
        val stale=record.autoSource.isNotBlank()&&record.autoFingerprint!=source?.fingerprint&&record.invoiceNumber.isBlank()
        AdmSheet(proformaDocumentLabel(state,record)+" ayrıntıları",{selected="";manualPdfId=""},year.toString()+" · Hafta "+week){
            Text(record.projectName,style=MaterialTheme.typography.titleMedium)
            FinanceStatus(status(record,source),record.invoiceNumber.isNotBlank())
            for(item in record.items)FinanceAmountRow(if(item.description=="Uren")"İşçilik · "+hoursText(item.quantity)+" saat" else if(item.description=="Kosten")"Giderler" else item.description,r2(item.quantity*item.price))
            AdmDivider()
            FinanceAmountRow("Ara toplam · KDV hariç",record.subtotal,strong=true)
            if(record.note.isNotBlank())Text(record.note)
            if(record.reference.isNotBlank())FinanceNotice("Referans: "+record.reference)
            if(record.invoiceNumber.isNotBlank())FinanceNotice("Fatura: "+record.invoiceNumber)
            if(stale)FinanceNotice("Güncel Werkbon ile kayıtlı belge farklı. Gönderilmiş kopya korunur.",true)
            if(generatingPdf)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(checkingOriginal)Text("PDF denetleniyor…",style=MaterialTheme.typography.bodySmall)
            else if(original!=null)AdmAction("PDF işlemleri",{openPdf(record,original)},icon=Icons.Default.PictureAsPdf,enabled=!generatingPdf&&(!stale||!record.canEditLocally()))
            else if(record.canEditLocally()&&source!=null)AdmAction("PDF hazırla",{openPdf(record)},icon=Icons.Default.PictureAsPdf,enabled=!generatingPdf&&!stale)
            else FinanceNotice("Kayıtlı orijinal PDF bulunamadı veya güncel kaynak eşleşmiyor.")
            if(record.canEditLocally()){
                AdmAction("Düzenle",{startEdit(record)},icon=Icons.Default.Edit,primary=false)
                AdmAction("Sil",{selected="";deleting=record.id},icon=Icons.Default.DeleteOutline,primary=false)
            }
        }
    }
    state.proformas.singleOrNull{it.id==editing}?.let{record->
        val source=WeeklyFinance.sourceForEdit(state,plan,record)
        AdmSheet("Proformayı düzenle",{editing="";manualPdfId=""},record.projectName){
            if(source!=null){
                val rebind=!proformaMatchesCustomer(record,source.customer)
                if(rebind){
                    FinanceNotice("Bu gönderilmemiş taslak eski müşteri kaydına bağlı. Yeni müşteri: "+source.customer.name+" · "+source.customer.btw+". Saatler ve fişler korunur; eski PDF kopyası değiştirilmez.",true)
                }
                FinanceSummary(source.hours,source.rate,source.expenses)
                AdmField("",editNote,{editNote=it.take(140)},icon=Icons.Default.Notes,placeholder="Açıklama (isteğe bağlı)")
                Picker("BTW",vatChoice.ifBlank{"BTW seçin"},listOf("%0","%6","%9","%12","%21"),{vatChoice=it},Modifier.fillMaxWidth())
                Text("Vergi oranını ve uygulanacak BTW rejimini doğrulayın. Müşteri ülkesine göre otomatik vergi seçilmez.",style=MaterialTheme.typography.bodySmall)
                AdmAction(if(rebind)"Müşteri bağlantısını güncelle ve kaydet" else "Değişiklikleri kaydet",{
                    val vat=vatChoice.removePrefix("%").toDoubleOrNull()
                    if(vat!=null&&mutate{current,p->
                        val fresh=current.proformas.singleOrNull{it.id==record.id}?:error("Belge bulunamadı.")
                        val input=WeeklyFinance.sourceForEdit(current,p,fresh)?:error("Kaynak değişti.")
                        check(fresh==record&&input.fingerprint==source.fingerprint){"Saatler veya müşteri değişti; tekrar açın."}
                        WeeklyFinance.edit(current,fresh,input,editNote,vat,rebindCustomer=rebind)
                    }){editing="";selected=record.id}
                },enabled=vatChoice.isNotBlank(),icon=Icons.Default.Check)
            }else{
                FinanceNotice("Bu haftada tek bir güvenli çalışma ve müşteri kaynağı bulunamadı. Gönderilmemiş taslak korunuyor.",true)
                val code=record.projectName.substringBefore(" - ").trim()
                val candidates=state.projects.filter{it.code.trim().equals(code,true)}
                if(candidates.isNotEmpty())candidates.forEach{project->
                    AdmListRow(TeamProjectKeys.label(project),project.customerName.ifBlank{"Müşteri seçilmedi"},Icons.Default.Folder)
                }
                plan.warnings.filter{it.substringBefore(" · ").substringBefore(" - ").trim().equals(code,true)}.forEach{FinanceNotice(it,true)}
                if(onProjects!=null)AdmAction("Projeler ekranını aç",{editing="";onProjects()},icon=Icons.Default.Edit,primary=false)
            }
        }
    }
    state.proformas.singleOrNull{it.id==deleting}?.let{record->
        AdmConfirm("Belgeyi sil","Taslak listeden kaldırılacak. Eski PDF kopyaları korunur; Yenile seçilene kadar tekrar hazırlanmaz.","Sil",
            onDismiss={deleting=""},destructive=true,onConfirm={
                if(mutate{current,p->
                    val fresh=current.proformas.singleOrNull{it.id==record.id}?:error("Belge bulunamadı.")
                    WeeklyFinance.delete(current,fresh,WeeklyFinance.sourceFor(current,p,fresh))
                })deleting=""
            })
    }
    LaunchedEffect(state,workRevision,expenseRevision){
        val record=pdfRecord
        if(record!=null&&record.canEditLocally()&&(
            state.proformas.singleOrNull{it.id==record.id}!=record||
                record.autoSource.isNotBlank()&&WeeklyFinance.sourceFor(state,plan,record)?.fingerprint!=record.autoFingerprint)){
            activePdf=null;pdfRecord=null
        }
    }
    activePdf?.let{file->
        fun close(){activePdf=null;pdfRecord=null}
        fun export(action:()->Unit){
            val record=pdfRecord?:return
            val ok=mutate{current,p->
                val fresh=current.proformas.singleOrNull{it.id==record.id}?:error("Belge bulunamadı.")
                check(fresh==record){"Belge değişti."}
                if(fresh.canEditLocally()&&requiresProforma(current,fresh)){
                    val source=WeeklyFinance.sourceFor(current,p,fresh)?:error("Önce müşteri ve çalışma bağlantısını düzeltin.")
                    if(fresh.autoSource.isNotBlank())check(source.fingerprint==fresh.autoFingerprint){"Werkbon değişti."}
                    check(abs(source.subtotal-fresh.subtotal)<.005){"Önce güncel tutarı kaydedin."}
                }
                current.copy(proformas=current.proformas.map{if(it.id==fresh.id)it.copy(exported=true) else it})
            }
            if(ok&&runCatching{Store.load(ctx).proformas.singleOrNull{it.id==record.id}?.exported==true}.getOrDefault(false)){
                close();action()
            }else{failed=true;notice="Belge durumu kaydedilemedi; dışa aktarılmadı.";close()}
        }
        AdmSheet("PDF işlemleri",::close,rememberPdfExportName(file)){
            AdmCard(padding=0.dp){
                AdmListRow("Görüntüle","PDF dosyasını aç",Icons.Default.Visibility,onClick={close();viewPdf(ctx,file)})
                AdmDivider()
                AdmListRow("İndir ve kaydet","Telefonun İndirilenler klasörüne kaydet",Icons.Default.Download,onClick={export{savePdfToDownloads(ctx,file)}})
                AdmDivider()
                AdmListRow("Paylaş","E-posta veya başka bir uygulama ile gönder",Icons.Default.Share,onClick={export{sharePdf(ctx,file)}})
            }
            AdmAction("Kapat",::close,Modifier.fillMaxWidth(),primary=false)
        }
    }
}

// New ADM Industrial document layout; previously archived originals remain unchanged.
internal fun createProformaPdfFile(
    ctx: Context, state: AppState, projectFullName: String, year: Int, week: Int,
    totalHours: Double, rate: Double, totalLabor: Double, totalExpenses: Double,
    subtotal: Double, btwRate: Double, btwAmount: Double, grandTotal: Double,
    note: String = "",
    writePdf: ((AdmPdfPages, File) -> Unit)? = null
): File {
    val file=File.createTempFile("proforma_",".pdf",ctx.cacheDir)
    try{
        AdmProformaPdf.pages(ctx,state,projectFullName,year,week,totalHours,rate,totalLabor,totalExpenses,
            subtotal,btwRate,btwAmount,grandTotal,note).use { plan ->
            if(writePdf==null)file.outputStream().use{output->plan.write(output)}
            else writePdf(plan,file)
        }
    }catch(e:Exception){
        file.delete()
        throw e
    }
    return file
}

fun showProformaPdfOptions(ctx: Context, file: File) {
    showPdfOptions(ctx, file)
}
