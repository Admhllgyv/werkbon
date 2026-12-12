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
    /** Project names are historical snapshots; only a unique existing code may join aliases.
     * This is a read-time grouping, not a rewrite of work, receipts or signed originals. */
    fun projectLabel(state:AppState,label:String):String {
        return resolveProject(state,label)?.let(TeamProjectKeys::label) ?: label
    }
    fun plan(state:AppState,year:Int,week:Int,work:List<WorkEntry>,expenses:List<Expense>,includeInvoiceHistory:Boolean=false):Plan{
        require(year in 1900..9999&&week in 1..LocalDate.of(year,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
        val sources=mutableListOf<Source>()
        val warnings=mutableListOf<String>()
        val costsByProject=expenses.groupBy{projectLabel(state,it.project)}
        for((label,rows) in work.groupBy{projectLabel(state,it.project)}.toSortedMap()){
            val project=resolveProject(state,label)
            val customer=customerForProject(state,label)
            if(project==null||state.projects.count{it.code.trim().equals(project.code.trim(),true)}!=1){
                warnings.add(label+" · Proje kodu bulunamadı veya birden fazla proje aynı kodu kullanıyor.")
                continue
            }
            if(customer==null){
                warnings.add(label+" · Projeler ekranındaki müşteri bağlantısı eksik veya birden fazla müşteriyle eşleşiyor.")
                continue
            }
            if(!includeInvoiceHistory&&BillitManager.duplicateWork(state,TeamProjectKeys.label(project),year,week)!=null)continue
            val rate=billingRate(customer,year)
            val hours=r2(rows.sumOf{it.hours()})
            val costs=costsByProject[label].orEmpty()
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
            resolveProject(state,record.projectName)==source.project
    /** Reuse only an explicitly chosen, consistent VAT rate for this same project and VAT identity.
     * Never infer VAT from the country or from a document without a saved tax choice. */
    private fun previousVat(state:AppState,source:Source):Double? =
        state.proformas.filter{!it.testArchived&&it.customerVat.isNotBlank()&&
            proformaMatchesCustomer(it,source.customer)&&
            (it.exported||it.invoiceNumber.isNotBlank())&&
            resolveProject(state,it.projectName)==source.project&&
            it.year in 1900..9999&&it.week in 1..53&&
            (it.year<source.year||it.year==source.year&&it.week<source.week)}
            .mapNotNull{it.vatRate}.distinct().singleOrNull()?.takeIf{it in listOf(0.0,6.0,9.0,12.0,21.0)}
    fun reconcile(state:AppState,plan:Plan):Result {
        val records=state.proformas.toMutableList()
        val superseded=state.supersededProformaIds.toMutableSet()
        val warnings=plan.warnings.toMutableList()
        for(source in plan.sources.filter{it.customer.proformaRequired}){
            val existing=records.filter{!it.testArchived&&it.id !in superseded&&!state.isReleasedSandboxProforma(it)&&samePeriod(state,it,source)}
            if(existing.isEmpty()){
                if(keys(state,source).none{it in state.suppressedProformas})records.add(source.proforma(vat=previousVat(state,source)))
                continue
            }
            val prior=existing.singleOrNull()
            if(prior==null||!requiresProforma(state,prior)||!proformaMatchesCustomer(prior,source.customer)){
                warnings.add(source.label+" · Dönem belgesi belirsiz veya müşteri değişmiş; otomatik belge oluşturulmadı.")
                continue
            }
            val validOrigin=prior.autoSource.isBlank()||prior.autoSource in keys(state,source)
            val snapshotChanged=if(prior.autoFingerprint.isBlank()){
                val labor=prior.items.singleOrNull{it.description=="Uren"}
                val expenses=prior.items.filter{it.description=="Kosten"}
                abs(prior.subtotal-source.subtotal)>=.005||
                    labor?.let{abs(it.quantity-source.hours)>=.005||abs(it.price-source.rate)>=.005}==true||
                    expenses.isNotEmpty()&&abs(expenses.sumOf{it.quantity*it.price}-source.expenses)>=.005
            } else prior.autoFingerprint!=source.fingerprint
            val vat=prior.vatRate.takeIf{prior.customerVat.isNotBlank()&&proformaMatchesCustomer(prior,source.customer)}
            if(validOrigin&&prior.canEditLocally()){
                if(snapshotChanged||prior.autoFingerprint.isNotBlank()&&prior.items!=source.items){
                    // Recompute the unsent document; retain an explicit choice only for the same VAT identity.
                    records[records.indexOf(prior)]=source.proforma(prior.id,prior.date,prior.note,vat)
                }
            }else if(validOrigin&&snapshotChanged&&prior.exported&&prior.reference.isBlank()&&prior.invoiceNumber.isBlank()&&
                keys(state,source).none{it in state.suppressedProformas}){
                // Review a new revision while the actual shared bytes remain under their original ID.
                records.add(source.proforma(note=prior.note,vat=vat))
                superseded.add(prior.id)
            }else if((prior.autoFingerprint.isNotBlank()&&prior.autoFingerprint!=source.fingerprint)||
                abs(prior.subtotal-source.subtotal)>=.005){
                warnings.add(source.label+" · Kayıtlı belge ile güncel Werkbon farklı. Eski belge korundu; düzeltme için kontrol gerekli.")
            }
        }
        return Result(if(records==state.proformas&&superseded==state.supersededProformaIds)state
            else state.copy(proformas=records,supersededProformaIds=superseded),warnings)
    }
    fun sourceFor(state:AppState,plan:Plan,record:Proforma):Source? =
        plan.sources.singleOrNull{source->source.customer.proformaRequired&&samePeriod(state,record,source)&&
            proformaMatchesCustomer(record,source.customer)&&requiresProforma(state,record)&&
            state.visibleProformas.count{samePeriod(state,it,source)}==1}
    /** An unsent draft can be repaired from a unique current work source even when its old VAT snapshot differs.
     * A caller must explicitly confirm that change; exported/referenced/invoiced originals never qualify. */
    fun sourceForEdit(state:AppState,plan:Plan,record:Proforma):Source? =
        if(!record.canEditLocally()||state.proformas.singleOrNull{it.id==record.id}!=record)null
        else plan.sources.singleOrNull{source->source.customer.proformaRequired&&samePeriod(state,record,source)&&
            requiresProforma(state,record)&&state.visibleProformas.count{samePeriod(state,it,source)}==1}
    fun edit(state:AppState,record:Proforma,source:Source,note:String,vat:Double,rebindCustomer:Boolean=false):AppState{
        require(state.proformas.singleOrNull{it.id==record.id}==record&&record.canEditLocally())
        require(sourceForEdit(state,Plan(listOf(source),emptyList()),record)==source)
        require(proformaMatchesCustomer(record,source.customer)||rebindCustomer)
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
    fun keys(state:AppState,source:Source):Set<String> = (listOf(source.key)+source.project.previous
        .filter{state.projectsForCode(it.code).singleOrNull()==source.project}
        .map{digest(source.year,source.week,it.code.trim().uppercase(Locale.ROOT))}).toSet()
    fun refresh(state:AppState,plan:Plan):Result =
        reconcile(state.copy(suppressedProformas=state.suppressedProformas.filterNot{key->plan.sources.any{key in keys(state,it)}}),plan)
}
