package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun WorkerPayEditor(original:Worker?,others:List<Worker>,onDismiss:()->Unit,onSave:(Worker)->Unit){
    val today=LocalDate.now()
    val latest=original?.let{WorkerPay.at(it,today)}
    var name by remember{mutableStateOf(original?.name.orEmpty())}
    var kind by remember{mutableStateOf(latest?.kind?:WorkerPayKind.HOURLY)}
    var start by remember{mutableStateOf(today.toString())}
    var rate by remember{mutableStateOf((latest?.hourlyRate?:original?.rate?:0.0).toString())}
    var enabled by remember{mutableStateOf(latest?.salaryEnabled?:false)}
    var salary by remember{mutableStateOf((latest?.salary?:0.0).toString())}
    var extra by remember{mutableStateOf((latest?.extra?:0.0).toString())}
    var meal by remember{mutableStateOf((latest?.meal?:0.0).toString())}
    var error by remember{mutableStateOf("")}
    AdmSheet(if(original==null)"Çalışan ekle" else original.name,onDismiss,"Ücret ve maliyet · tarihli kayıt"){
        if(original==null)AdmField("Çalışan adı",name,{name=it},icon=Icons.Default.PersonOutline)
        else AdmListRow(original.name,"Geçmiş kayıtlarla bağlı çalışan",Icons.Default.PersonOutline)
        Picker("Çalışan türü",kind.label,WorkerPayKind.entries.map{it.label},{v->kind=WorkerPayKind.entries.single{it.label==v}})
        AdmField("Başlangıç tarihi (YYYY-AA-GG)",start,{start=it},icon=Icons.Default.CalendarToday)
        if(kind.hourly){
            AdmField("Saatlik çalışan / taşeron ödemesi (€)",rate,{rate=it},keyboardType=KeyboardType.Decimal,icon=Icons.Default.Payments)
        }else{
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(enabled,{enabled=it})
                Text("Maaş ödemesi etkin")
            }
            AdmField("Net aylık maaş (€)",salary,{salary=it},keyboardType=KeyboardType.Decimal)
            AdmField("Ek ödeme (€)",extra,{extra=it},keyboardType=KeyboardType.Decimal)
            AdmField("Yemek (€)",meal,{meal=it},keyboardType=KeyboardType.Decimal)
            val total=listOf(salary,extra,meal).map{it.replace(',','.').toDoubleOrNull()}
            if(total.all{it!=null&&it.isFinite()&&it>=0})FinanceAmountRow("Aylık ödeme",if(enabled)total.filterNotNull().sum() else 0.0,strong=true)
            Text("Kapalı veya sıfır maaş için düşüm yapılmaz. Saatlik ücret uygulanmaz.",style=MaterialTheme.typography.bodySmall)
        }
        Text("Önceki tarihler korunur. Yeni kayıt yalnız seçilen tarihten sonraki hesapları etkiler. Başlangıç tarihini dikkatle seçin.",style=MaterialTheme.typography.bodySmall)
        original?.let{w->
            AdmSection("Ücret geçmişi",Icons.Default.History)
            if(w.payTerms.isEmpty())Text("Eski saatlik ücret: "+money(w.rate)+"/sa",style=MaterialTheme.typography.bodySmall)
            WorkerPay.terms(w).asReversed().forEach{t->AdmListRow(t.start+" · "+t.kind.label,
                if(t.kind.hourly)money(t.hourlyRate)+"/sa" else if(t.salaryEnabled)money(t.monthly)+"/ay" else "Maaş kapalı",Icons.Default.Payments)}
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        AdmAction("Değişiklikleri kaydet",{
            try{
                require(name.isNotBlank()&&others.none{it.name.trim().equals(name.trim(),true)}){"Çalışan adı boş veya tekrarlı."}
                fun number(s:String)=s.trim().replace(',','.').toDoubleOrNull()?.takeIf{it.isFinite()&&it>=0}?:error("Geçerli ücret girin.")
                val date=LocalDate.parse(start.trim()).toString()
                val term=if(kind.hourly)WorkerPayTerm(date,kind,number(rate)) else WorkerPayTerm(date,kind,0.0,enabled,number(salary),number(extra),number(meal))
                val worker=original?:Worker(name.trim(),if(kind.hourly)term.hourlyRate else 0.0)
                if(kind==WorkerPayKind.OWNER)require(others.none{WorkerPay.kind(it,LocalDate.parse(date))==WorkerPayKind.OWNER}){"Aynı dönemde yalnız bir firma sahibi tanımlayın."}
                onSave(WorkerPay.append(worker,term))
            }catch(e:Exception){error=e.message?:"Ücret bilgileri geçersiz."}
        },icon=Icons.Default.Check)
        AdmAction("Vazgeç",onDismiss,primary=false)
    }
}
