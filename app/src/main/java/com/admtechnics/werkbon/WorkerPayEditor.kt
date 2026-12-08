package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal fun payTermLabel(t:WorkerPayTerm)=if(t.kind.hourly)money(t.hourlyRate)+" / saat" else if(t.salaryEnabled)money(t.monthly)+" / ay" else "Maaş kapalı"

@Composable
internal fun WorkerPayEditor(original:Worker?,others:List<Worker>,onDismiss:()->Unit,onSave:(Worker)->Unit){
    val today=LocalDate.now()
    val latest=original?.let{WorkerPay.at(it,today)}
    var name by remember{mutableStateOf(original?.name.orEmpty())}
    var kind by remember{mutableStateOf(latest?.kind?:WorkerPayKind.HOURLY)}
    val date=today.toString()
    var rate by remember{mutableStateOf((latest?.hourlyRate?:original?.rate?:0.0).toString())}
    var enabled by remember{mutableStateOf(latest?.salaryEnabled?:false)}
    var salary by remember{mutableStateOf((latest?.salary?:0.0).toString())}
    var extra by remember{mutableStateOf((latest?.extra?:0.0).toString())}
    var meal by remember{mutableStateOf((latest?.meal?:0.0).toString())}
    var error by remember{mutableStateOf("")}
    val history=original?.let(WorkerPay::terms).orEmpty()
    var proposed by remember{mutableStateOf<Pair<WorkerPayTerm,WorkerPayTerm>?>(null)}
    var showRevisions by remember{mutableStateOf(false)}
    AdmSheet(if(original==null)"Çalışan ekle" else original.name,onDismiss,"Ücret ve maliyet · tarihli kayıt"){
        if(original==null)AdmField("Çalışan adı",name,{name=it},icon=Icons.Default.PersonOutline)
        else AdmCard{
            AdmSection("Bugün geçerli ücret",Icons.Default.Payments)
            Text(latest?.let(::payTermLabel)?:money(original.rate)+" / saat",style=MaterialTheme.typography.titleLarge,color=MaterialTheme.colorScheme.primary)
            Text(latest?.let{it.start+" tarihinden itibaren"}?:"Eski saatlik kayıt",style=MaterialTheme.typography.bodySmall)
        }
        Picker("Çalışan türü",kind.label,WorkerPayKind.entries.map{it.label},{v->kind=WorkerPayKind.entries.single{it.label==v}})
        if(kind.hourly){
            AdmField("Saatlik çalışan / taşeron ödemesi (€)",rate,{rate=it},keyboardType=KeyboardType.Decimal,icon=Icons.Default.Payments)
        }else{
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(enabled,{enabled=it})
                Text("Maaş ödemesi etkin")
            }
            AdmField("Net aylık maaş (€)",salary,{salary=it},Modifier.testTag("pay-salary"),keyboardType=KeyboardType.Decimal)
            AdmField("Ek ödeme (€)",extra,{extra=it},Modifier.testTag("pay-extra"),keyboardType=KeyboardType.Decimal)
            AdmField("Yemek (€)",meal,{meal=it},Modifier.testTag("pay-meal"),keyboardType=KeyboardType.Decimal)
            val total=listOf(salary,extra,meal).map{it.replace(',','.').toDoubleOrNull()}
            if(total.all{it!=null&&it.isFinite()&&it>=0})FinanceAmountRow("Aylık ödeme",if(enabled)total.filterNotNull().sum() else 0.0,strong=true)
            Text("Kapalı veya sıfır maaş için düşüm yapılmaz. Saatlik ücret uygulanmaz.",style=MaterialTheme.typography.bodySmall)
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        AdmAction("Ücret bilgilerini kaydet",{
            try{
                require(name.isNotBlank()&&others.none{it.name.trim().equals(name.trim(),true)}){"Çalışan adı boş veya tekrarlı."}
                fun number(s:String)=s.trim().replace(',','.').toDoubleOrNull()?.takeIf{it.isFinite()&&it>=0}?:error("Geçerli ücret girin.")
                val term=if(kind.hourly)WorkerPayTerm(date,kind,number(rate)) else WorkerPayTerm(date,kind,0.0,enabled,number(salary),number(extra),number(meal))
                val worker=original?:Worker(name.trim(),0.0)
                if(kind==WorkerPayKind.OWNER)require(others.none{WorkerPay.kind(it,LocalDate.parse(date))==WorkerPayKind.OWNER}){"Aynı dönemde yalnız bir firma sahibi tanımlayın."}
                val old=history.singleOrNull{it.start==date}
                if(old!=null&&old!=term){proposed=old to term;error=""}
                else onSave(if(old==term)worker else WorkerPay.append(worker,term))
            }catch(e:Exception){error=e.message?:"Ücret bilgileri geçersiz."}
        },icon=Icons.Default.Check)
        Text("Ücret değişiklikleri bugün geçerli olur. Önceki çalışma ve ücret kayıtları geçmişte kalır.",style=MaterialTheme.typography.bodySmall)
        original?.let{w->
            AdmSection("Ücret geçmişi",Icons.Default.History)
            if(history.isEmpty())Text("Eski saatlik ücret: "+money(w.rate)+"/sa",style=MaterialTheme.typography.bodySmall)
            history.filter{it.start<=date}.asReversed().forEach{t->
                val status=if(t==latest)"Geçerli" else "Önceki"
                AdmListRow(t.start+" · "+t.kind.label,status+" · "+payTermLabel(t),Icons.Default.Payments)
            }
            if(w.payRevisions.isNotEmpty()){
                AdmAction(if(showRevisions)"Düzeltme geçmişini gizle" else "Düzeltme geçmişi ("+w.payRevisions.size+")",{showRevisions=!showRevisions},primary=false,icon=Icons.Default.History)
                if(showRevisions)w.payRevisions.asReversed().forEach{r->
                    AdmListRow(r.previous.start+" · "+payTermLabel(r.previous),if(r.action=="CORRECTED")"Düzeltmeden önceki değer · "+r.changedAt else "Kaldırılan plan · "+r.changedAt,Icons.Default.History)
                }
            }
        }
        AdmAction("Vazgeç",onDismiss,primary=false)
    }
    proposed?.let{(old,next)->
        AlertDialog(onDismissRequest={proposed=null},title={Text("Aynı tarihli ücreti düzelt")},
            text={Text(old.start+"\n"+payTermLabel(old)+" → "+payTermLabel(next)+"\n\nDiğer tarihli kayıtlar korunur; önceki değer düzeltme geçmişinde saklanır.")},
            confirmButton={TextButton(onClick={
                try{onSave(WorkerPay.correct(requireNotNull(original),old,next));proposed=null}
                catch(e:Exception){error=e.message?:"Düzeltme kaydedilemedi.";proposed=null}
            }){Text("Düzeltmeyi kaydet")}},dismissButton={TextButton(onClick={proposed=null}){Text("Vazgeç")}})
    }
}
