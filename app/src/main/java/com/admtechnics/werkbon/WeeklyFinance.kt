package com.admtechnics.werkbon

import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/** Local, source-derived weekly documents. No transport or tax decisions. */
internal object WeeklyFinance {
    data class Source(val key:String,val fingerprint:String,val label:String,val project:Project,
        val customer:Customer,val year:Int,val week:Int,val hours:Double,val rate:Double,
        val expenses:Double,val subtotal:Double){
        val items get()=listOf(ProformaItem("Uren",hours,rate),ProformaItem("Kosten",1.0,expenses))
        fun proforma(id:String=UUID.randomUUID().toString(),date:String=LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
            note:String="",vat:Double?=null)=Proforma(id,label,date,items,note,year,week,subtotal,
                approvalRequired=true,customerVat=vatId(customer),vatRate=vat,
                autoSource=key,autoFingerprint=fingerprint)
    }
    data class Plan(val sources:List<Source>,val warnings:List<String>)
    data class Result(val state:AppState,val warnings:List<String>)
    internal fun vatId(c:Customer)=c.btw.filter{it.isLetterOrDigit()}.uppercase(Locale.ROOT)
    internal fun digest(vararg parts:Any?):String=MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString(""){v->val s=v.toString();s.length.toString()+":"+s}.toByteArray(Charsets.UTF_8))
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    fun plan(state:AppState,year:Int,week:Int,work:List<WorkEntry>,expenses:List<Expense>):Plan{
        require(year in 1900..9999&&week in 1..LocalDate.of(year,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
        val sources=mutableListOf<Source>()
        val warnings=mutableListOf<String>()
        // Labels saved with older project names are snapshots. Resolve once,
        // group only the same unambiguous project, and include its older receipts.
        val groups=work.groupBy{resolveProject(state,it.project)}
        groups[null].orEmpty().map{it.project}.distinct().sorted().forEach{label->
            warnings.add(label+" · Proje kaydı bulunamadı veya proje kimliği belirsiz.")
        }
        for((project,rows) in groups.entries.filter{it.key!=null}.sortedBy{TeamProjectKeys.label(it.key!!)}.map{it.key!! to it.value}){
            val label=TeamProjectKeys.label(project)
            val customer=customerForProject(state,label)
            val count=state.projects.count{it.code.trim().equals(project.code.trim(),true)}
            if(count!=1){
                warnings.add(label+" · Aynı proje koduna sahip "+count+" kayıt var. Projeler bölümünde kodu kontrol edin.")
                continue
            }
            if(customer==null){
                warnings.add(label+" · Bağlı müşteri kartı bulunamadı veya müşteri adı tekrarlı.")
                continue
            }
            if(BillitManager.duplicateWork(state,TeamProjectKeys.label(project),year,week)!=null)continue
            val rate=billingRate(customer,year)
            val hours=r2(rows.sumOf{it.hours()})
            val costs=expenses.filter{resolveProject(state,it.project)==project}
            val amount=r2(costs.sumOf{it.amount})
            val subtotal=r2(r2(hours*rate)+amount)
            if(vatId(customer).isBlank()||!rate.isFinite()||rate<0||!hours.isFinite()||hours<=0||
                rows.any{it.netMinutes()<=0}||costs.any{!it.amount.isFinite()||it.amount<0}||!subtotal.isFinite()||subtotal<=0){
                warnings.add(label+" · Saat, ücret, gider veya BTW bilgisi eksik.")
                continue
            }
            val key=digest(year,week,project.code.trim().uppercase(Locale.ROOT))
            val fingerprint=digest(key,label,project,customer,state.compName,state.compStreet,state.compHouseNumber,
                state.compZipCode,state.compCity,state.compCountry,state.compEmail,state.compGsm,state.compBtw,
                state.compIban,state.compBic,state.compLogoPath,rate,
                rows.map{it.toString()}.sorted(),costs.map{listOf(it.id,it.day,it.project,it.amount,it.image,it.receiptDate).toString()}.sorted())
            sources.add(Source(key,fingerprint,label,project,customer,year,week,hours,rate,amount,subtotal))
        }
        return Plan(sources,warnings)
    }
    fun samePeriod(state:AppState,record:Proforma,source:Source):Boolean =
        record.year==source.year&&record.week==source.week&&
            (record.autoSource==source.key||resolveProject(state,record.projectName)==source.project||
                record.projectName.substringBefore(" - ").trim().equals(source.project.code.trim(),true))
    fun reconcile(state:AppState,plan:Plan):Result {
        val records=state.proformas.toMutableList()
        val warnings=plan.warnings.toMutableList()
        for(source in plan.sources.filter{it.customer.proformaRequired}){
            val existing=records.filter{samePeriod(state,it,source)}
            if(existing.isEmpty()){
                if(source.key !in state.suppressedProformas)records.add(source.proforma())
                continue
            }
            val prior=existing.singleOrNull()
            if(prior==null||!requiresProforma(state,prior)||!proformaMatchesCustomer(prior,source.customer)){
                warnings.add(source.label+" · Dönem belgesi belirsiz veya müşteri değişmiş; otomatik belge oluşturulmadı.")
                continue
            }
            if(prior.autoSource==source.key&&prior.canEditLocally()){
                if(prior.autoFingerprint!=source.fingerprint||prior.items!=source.items||abs(prior.subtotal-source.subtotal)>=.005){
                    // Preserve the deliberately selected tax for this same customer/VAT; regenerate the draft PDF.
                    records[records.indexOf(prior)]=source.proforma(prior.id,prior.date,prior.note,prior.vatRate)
                }
            }else if((prior.autoFingerprint.isNotBlank()&&prior.autoFingerprint!=source.fingerprint)||
                abs(prior.subtotal-source.subtotal)>=.005){
                warnings.add(source.label+" · Kayıtlı belge ile güncel Werkbon farklı. Eski belge korundu; düzeltme için kontrol gerekli.")
            }
        }
        return Result(if(records==state.proformas)state else state.copy(proformas=records),warnings)
    }
    fun sourceFor(state:AppState,plan:Plan,record:Proforma):Source? =
        plan.sources.singleOrNull{source->source.customer.proformaRequired&&samePeriod(state,record,source)&&
            proformaMatchesCustomer(record,source.customer)&&requiresProforma(state,record)&&
            state.proformas.count{samePeriod(state,it,source)}==1}
    fun sourceIssue(state:AppState,plan:Plan,record:Proforma):String{
        val project=resolveProject(state,record.projectName)
        val label=project?.let(TeamProjectKeys::label)?:record.projectName
        plan.warnings.firstOrNull{it.startsWith(label+" · ")||it.startsWith(record.projectName+" · ")}
            ?.let{return it.substringAfter(" · ")}
        val customer=customerForProject(state,record.projectName)
        return when{
            project==null->"Proje kaydı bulunamadı veya belirsiz. Projeler bölümünü kontrol edin."
            customer==null->"Bağlı müşteri kartı bulunamadı veya tekrarlı."
            !proformaMatchesCustomer(record,customer)->"Belgedeki BTW ile müşteri farklı. BE/NL müşteri kartını kontrol edin."
            !customer.proformaRequired->"Bu müşteri proforma istemiyor."
            plan.sources.any{samePeriod(state,record,it)&&state.proformas.count{p->samePeriod(state,p,it)}>1}->"Bu proje ve haftada birden fazla belge var. Orijinalleri koruyarak kontrol edin."
            BillitManager.duplicateWork(state,label,record.year,record.week)!=null->"Bu hafta daha önce faturalanmış. Eski belge korunuyor."
            else->"Bu haftanın güncel Werkbon saatleri veya giderleri doğrulanamadı."
        }
    }
    fun edit(state:AppState,record:Proforma,source:Source,note:String,vat:Double):AppState{
        require(state.proformas.singleOrNull{it.id==record.id}==record&&record.canEditLocally())
        require(samePeriod(state,record,source)&&proformaMatchesCustomer(record,source.customer))
        require(vat in listOf(0.0,6.0,9.0,12.0,21.0))
        val next=source.proforma(record.id,record.date,note.trim().take(140),vat)
        val changed=if(record.copy(pdfId="")==next)record else next
        return state.copy(proformas=state.proformas.map{if(it.id==record.id)changed else it})
    }
    fun delete(state:AppState,record:Proforma,source:Source?):AppState{
        require(state.proformas.singleOrNull{it.id==record.id}==record&&record.canEditLocally())
        val key=record.autoSource.ifBlank{source?.key.orEmpty()}
        return state.copy(proformas=state.proformas.filterNot{it.id==record.id},
            suppressedProformas=(state.suppressedProformas+listOf(key).filter{it.isNotBlank()}).distinct())
    }
    fun refresh(state:AppState,plan:Plan):Result =
        reconcile(state.copy(suppressedProformas=state.suppressedProformas.filterNot{key->plan.sources.any{it.key==key}}),plan)
}
