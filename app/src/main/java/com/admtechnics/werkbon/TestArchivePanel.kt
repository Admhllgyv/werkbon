package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.io.File

/** Reversible local archive. Never invokes Billit or deletes a file. */
@Composable
internal fun TestArchivePanel(state:AppState,onChange:(AppState)->Unit) {
    val ctx=LocalContext.current
    var archived by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var invoiceNumbers by remember(state.sentInvoices,state.proformas,archived){mutableStateOf(emptySet<String>())}
    var proformaIds by remember(state.sentInvoices,state.proformas,archived){mutableStateOf(emptySet<String>())}
    var verified by remember(state.sentInvoices,state.proformas,archived){mutableStateOf(false)}
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var activePdf by remember { mutableStateOf<File?>(null) }
    val selectedCount=invoiceNumbers.size+proformaIds.size
    val archiveCount=state.sentInvoices.count{it.testArchived&&!state.isClearedSandboxInvoice(it)}+
        state.proformas.count{it.testArchived&&!state.isClearedSandboxProforma(it)}
    val records=state.sentInvoices.filter{it.testArchived==archived&&!state.isClearedSandboxInvoice(it)&&
        "${it.invoiceNumber} ${it.customerName} ${it.projectName} ${it.reference} ${it.date}".contains(query.trim(),true)}.asReversed()
    val documents=state.proformas.filter{it.testArchived==archived&&!state.isClearedSandboxProforma(it)&&
        "${it.id} ${it.projectName} ${it.reference} ${it.invoiceNumber} ${it.year} ${it.week}".contains(query.trim(),true)}.asReversed()
    AdmCard {
        AdmSection("Test kayıtları",Icons.Default.Inventory2)
        Text("Yalnızca test olduğunu doğruladığınız kayıtları arşive alın. Hiçbir fatura, çalışma kaydı veya PDF silinmez. Billit'teki kayıtlar değişmez.",
            style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            AdmAction("Ana liste",{archived=false;error=""},Modifier.weight(1f),Icons.Default.List,primary=!archived)
            AdmAction("Test arşivi ($archiveCount)",{archived=true;error=""},Modifier.weight(1f),Icons.Default.Inventory2,primary=archived)
        }
        AdmField("",query,{query=it},icon=Icons.Default.Search,placeholder="Fatura, proje veya referans ara…")
        Text(if(archived)"Seçilen kayıtlar ana listeye geri getirilebilir." else
            "Eski faturaların ortamı bilinmiyor. Billit'ten kontrol edin. Arşiv, aynı çalışmanın yeniden faturalanmasına izin vermez.",
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SandboxResetPanel(state,onChange)
    if(records.isNotEmpty()) {
        AdmSection("Faturalar",Icons.Default.ReceiptLong)
        AdmCard(padding=0.dp) {
            records.take(100).forEachIndexed{index,row->
                if(index>0)AdmDivider()
                val unique=row.invoiceNumber.isNotBlank()&&state.sentInvoices.count{it.invoiceNumber.trim().equals(row.invoiceNumber.trim(),true)}==1
                val allowed=unique&&(archived||row.environment!=InvoiceEnvironment.PRODUCTION)
                ArchiveSelectionRow(row.invoiceNumber,row.customerName+" · "+row.projectName,
                    row.date+" · "+money(row.amount)+" · "+invoiceEnvironmentLabel(row.environment),
                    row.reference, row.invoiceNumber in invoiceNumbers,allowed){
                    invoiceNumbers=if(it)invoiceNumbers+row.invoiceNumber else invoiceNumbers-row.invoiceNumber
                    verified=false;error=""
                }
                SandboxInvoiceReleaseAction(state,row,onChange)
                if(!allowed)Text("Bu kayıt korunuyor: canlı ortam veya belirsiz kimlik.",
                    modifier=Modifier.padding(horizontal=12.dp,vertical=5.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if(records.size>100)Text("İlk 100 fatura gösteriliyor. Arama ile daraltın.",style=MaterialTheme.typography.bodySmall)
    }
    if(documents.isNotEmpty()){
        AdmSection("Proformalar ve çalışma dökümleri",Icons.Default.Description)
        AdmCard(padding=0.dp){
            documents.take(100).forEachIndexed{index,row->
                if(index>0)AdmDivider()
                val unique=row.id.isNotBlank()&&state.proformas.count{it.id==row.id}==1
                val linked=if(row.invoiceNumber.isBlank())null else state.sentInvoices.singleOrNull{it.invoiceNumber.trim().equals(row.invoiceNumber.trim(),true)}
                val allowed=unique&&(archived||row.invoiceNumber.isBlank()||(linked!=null&&linked.environment!=InvoiceEnvironment.PRODUCTION))
                ArchiveSelectionRow(row.projectName,"${row.year} · Hafta ${row.week} · ${money(row.subtotal)}",
                    row.date+" · "+proformaStatusLabel(state,row),
                    listOf(row.reference,row.invoiceNumber.takeIf{it.isNotBlank()}?.let{"Fatura: $it"}.orEmpty()).filter{it.isNotBlank()}.joinToString(" · "),
                    row.id in proformaIds,allowed){
                    proformaIds=if(it)proformaIds+row.id else proformaIds-row.id;verified=false;error=""
                }
                TextButton(onClick={
                    try {
                        activePdf=originalProformaPdf(ctx,row)
                        if(activePdf==null)error="Bu belgenin orijinal PDF dosyası bulunamadı."
                    }catch(e:Exception){error=e.message?:"PDF okunamadı."}
                },modifier=Modifier.padding(start=44.dp)) {Text("Orijinal PDF'yi görüntüle")}
                if(!allowed)Text("Bu belge korunuyor: bağlı fatura veya kimlik doğrulanamadı.",
                    modifier=Modifier.padding(horizontal=12.dp,vertical=5.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if(documents.size>100)Text("İlk 100 belge gösteriliyor. Arama ile daraltın.",style=MaterialTheme.typography.bodySmall)
    }
    if(records.isEmpty()&&documents.isEmpty())AdmCard{AdmEmpty("Kayıt bulunamadı",if(archived)"Test arşivi boş veya arama sonucu yok." else "Ana listede eşleşen kayıt yok.",Icons.Default.Inventory2)}
    AdmCard{
        Text("$selectedCount kayıt seçildi",style=MaterialTheme.typography.titleSmall)
        if(!archived) Row(Modifier.fillMaxWidth().toggleable(value=verified,enabled=selectedCount>0,role=Role.Checkbox,onValueChange={verified=it}),
            verticalAlignment=Alignment.CenterVertically){
            Checkbox(checked=verified,onCheckedChange=null,enabled=selectedCount>0)
            Text("Seçilen kayıtların yalnızca test olduğunu doğruladım.",style=MaterialTheme.typography.bodyMedium)
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        AdmAction(if(archived)"Seçilenleri geri getir" else "Seçilenleri arşive al",{
            try{
                changeTestArchive(state,invoiceNumbers,proformaIds,!archived,verified)
                confirm=true;error=""
            }catch(e:IllegalArgumentException){error=e.message.orEmpty()}
        },icon=if(archived)Icons.Default.Restore else Icons.Default.Inventory2,enabled=selectedCount>0&&(archived||verified))
        if(selectedCount>0)TextButton(onClick={invoiceNumbers=emptySet();proformaIds=emptySet();verified=false;error=""}){Text("Seçimi temizle")}
    }
    if(confirm)AdmConfirm(if(archived)"Kayıtları geri getir" else "Test arşivine al",
        if(archived)"$selectedCount kayıt ana listeye dönecek. Billit verisi değişmeyecek."
        else "$selectedCount kayıt ana listeden kaldırılacak. Veriler ve PDF'ler korunacak; aynı faturayı yeniden göndermek mümkün olmayacak.",
        if(archived)"Geri getir" else "Arşive al",{
            confirm=false
            try{
                val updated=changeTestArchive(state,invoiceNumbers,proformaIds,!archived,verified)
                onChange(updated)
                invoiceNumbers=emptySet();proformaIds=emptySet();verified=false;error=""
            }catch(e:Exception){error=e.message?:"Arşiv kaydedilemedi."}
        },{confirm=false})
    activePdf?.let{file->PdfActionDialog(file){activePdf=null}}
}

@Composable
private fun ArchiveSelectionRow(title:String,subtitle:String,details:String,reference:String,
                                checked:Boolean,enabled:Boolean,onChecked:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).toggleable(value=checked,enabled=enabled,role=Role.Checkbox,onValueChange=onChecked)
        .padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Checkbox(checked=checked,onCheckedChange=null,enabled=enabled)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(title,style=MaterialTheme.typography.labelLarge)
            Text(subtitle,style=MaterialTheme.typography.bodySmall)
            Text(details,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(reference.isNotBlank())Text(reference,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
