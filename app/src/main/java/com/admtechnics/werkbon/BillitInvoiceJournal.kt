package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Durable reservation, written before any POST. A lost response is never permission to retry. */
internal data class PendingBillitInvoice(val invoice:SentInvoice,val partyId:String,val subtotal:Double,val key:String,val orderId:Long=0) {
    companion object {
        private fun digest(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
        fun key(invoice:SentInvoice,partyId:String):String= "ADM"+digest(JSONArray(listOf(
            "weekly-invoice-v1",invoice.environment.name,partyId,
            invoice.workCustomerVat.uppercase(Locale.ROOT),invoice.workProjectCode.trim().uppercase(Locale.ROOT),
            invoice.workYear,invoice.workWeek)+if(invoice.sandboxReplacement)listOf("sandbox-replacement") else emptyList()).toString())
        fun create(invoice:SentInvoice,partyId:String,subtotal:Double):PendingBillitInvoice =
            PendingBillitInvoice(invoice,partyId,subtotal,key(invoice,partyId)).also{it.validate()}
        fun parse(j:JSONObject):PendingBillitInvoice {
            require(j.getInt("version")==1)
            val row=j.getJSONObject("invoice")
            val invoice=SentInvoice(row.getString("number"),row.getString("date"),row.getString("customer"),row.getString("project"),
                row.getDouble("total"),row.getString("reference"),row.getInt("year"),row.getInt("week"),row.getString("projectCode"),
                row.getString("customerVat"),InvoiceEnvironment.valueOf(row.getString("environment")),sandboxReplacement=row.optBoolean("sandboxReplacement"))
            return PendingBillitInvoice(invoice,j.getString("partyId"),j.getDouble("subtotal"),j.getString("key"),j.getLong("orderId")).also{it.validate()}
        }
    }
    fun validate(){
        require(invoice.environment in listOf(InvoiceEnvironment.SANDBOX,InvoiceEnvironment.PRODUCTION)&&
            partyId.matches(Regex("[1-9][0-9]{0,9}"))&&partyId.toLong()<=Int.MAX_VALUE)
        require(invoice.invoiceNumber.matches(Regex("[A-Za-z0-9_-]{1,120}"))&&invoice.workYear in 2000..2100&&
            invoice.workWeek in 1..LocalDate.of(invoice.workYear,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
        require(invoice.workProjectCode.isNotBlank()&&invoice.workCustomerVat.isNotBlank()&&invoice.customerName.isNotBlank()&&invoice.projectName.isNotBlank())
        require(listOf(invoice.invoiceNumber,invoice.date,invoice.customerName,invoice.projectName,invoice.reference,invoice.workProjectCode,invoice.workCustomerVat).all{it.length<=500&&it.none{c->c.isISOControl()}})
        require(!invoice.sandboxReplacement||invoice.environment==InvoiceEnvironment.SANDBOX)
        require(subtotal.isFinite()&&subtotal>0&&invoice.amount.isFinite()&&invoice.amount>=subtotal-.005&&invoice.amount>0)
        require(invoice.billitOrderId==0L&&invoice.billitExternalKey.isEmpty()&&!invoice.testArchived&&orderId in 0..Int.MAX_VALUE.toLong()&&key==key(invoice,partyId))
    }
    fun json():JSONObject=JSONObject().put("version",1).put("partyId",partyId).put("subtotal",subtotal).put("key",key).put("orderId",orderId)
        .put("invoice",JSONObject().put("number",invoice.invoiceNumber).put("date",invoice.date).put("customer",invoice.customerName)
            .put("project",invoice.projectName).put("total",invoice.amount).put("reference",invoice.reference)
            .put("year",invoice.workYear).put("week",invoice.workWeek).put("projectCode",invoice.workProjectCode)
            .put("customerVat",invoice.workCustomerVat).put("environment",invoice.environment.name).put("sandboxReplacement",invoice.sandboxReplacement))
    /** Verify the full returned order, not merely an HTTP status or an invoice number. */
    fun verifiedId(row:JSONObject):Long{
        validate()
        val id=row.getLong("OrderID")
        require(id in 1..Int.MAX_VALUE.toLong()&&(orderId==0L||orderId==id)){"Billit belge kimliği uyuşmuyor."}
        require(row.getString("CompanyID")==partyId&&row.getString("OrderNumber")==invoice.invoiceNumber&&
            row.getString("ExternalProviderID")==key&&row.getString("OrderType")=="Invoice"&&row.getString("OrderDirection")=="Income"&&
            row.getString("Currency")=="EUR"&&row.optString("Reference","").trim()==invoice.reference.trim()){"Billit fatura kimliği uyuşmuyor."}
        val party=row.optJSONObject("CounterParty")?:row.getJSONObject("Customer")
        val vat=party.getString("VATNumber").filter{it.isLetterOrDigit()}.uppercase(Locale.ROOT)
        require(vat==invoice.workCustomerVat.uppercase(Locale.ROOT)){"Billit müşteri BTW numarası uyuşmuyor."}
        val ex=row.getDouble("TotalExcl");val inc=row.getDouble("TotalIncl")
        require(ex.isFinite()&&inc.isFinite()&&abs(ex-subtotal)<.005&&abs(inc-invoice.amount)<.005){"Billit fatura tutarı uyuşmuyor."}
        return id
    }
}
internal object BillitInvoiceJournal{
    const val FILE="werkbon_billit_pending.json"
    private val mutable=MutableStateFlow(0L)
    val changes:StateFlow<Long> = mutable
    fun read(ctx:Context):PendingBillitInvoice?=DataFiles.withLock {
        val raw=JSONObject(DataFiles.readText(ctx,FILE)?:"{}")
        if(raw.length()==0)null else PendingBillitInvoice.parse(raw)
    }
    fun requireClear(ctx:Context){check(read(ctx)==null){"Önce Faturalar ekranındaki yarım kalan Billit işlemini doğrulayın."}}
    private fun write(ctx:Context,p:PendingBillitInvoice?){
        DataFiles.writeText(ctx,FILE,p?.json()?.toString()?:"{}")
        mutable.value=mutable.value+1
    }
    fun reserve(ctx:Context,p:PendingBillitInvoice)=DataFiles.withLock{
        p.validate();require(p.orderId==0L);requireClear(ctx)
        val current=Store.load(ctx)
        check(current.sentInvoices.none{it.invoiceNumber.equals(p.invoice.invoiceNumber,true)}){"Fatura numarası zaten kayıtlı."}
        check(BillitManager.duplicateWork(current,p.invoice.projectName,p.invoice.workYear,p.invoice.workWeek,p.invoice.environment)==null){"Bu çalışma daha önce faturalanmış."}
        val reference=p.invoice.reference.substringBefore('/').trim()
        check(reference.isBlank()||current.invoiceSendHistory(p.invoice.environment).none{it.reference.substringBefore('/').trim().equals(reference,true)}){"Sipariş numarası zaten kayıtlı."}
        write(ctx,p)
    }
    fun acknowledge(ctx:Context,p:PendingBillitInvoice,id:Long):PendingBillitInvoice=DataFiles.withLock{
        check(read(ctx)==p&&p.orderId==0L)
        val accepted=p.copy(orderId=id);accepted.validate();check(id>0)
        write(ctx,accepted);accepted
    }
    fun complete(ctx:Context,p:PendingBillitInvoice,body:JSONObject):AppState=DataFiles.withLock{
        check(read(ctx)==p){"Billit işlem kaydı değişti."}
        val id=p.verifiedId(body)
        val result=p.invoice.copy(billitOrderId=id,billitExternalKey=p.key,workSubtotal=p.subtotal)
        val current=Store.load(ctx)
        val byNumber=current.sentInvoices.filter{it.invoiceNumber.equals(result.invoiceNumber,true)}
        val confirmed=byNumber.singleOrNull()?.takeIf{prior->
            val source=prior.copy(localHidden=false,localNote="")
            source==result||source==result.copy(workSubtotal=null)
        }?:result
        check(byNumber.isEmpty()||byNumber==listOf(confirmed)){"Yerel fatura numarası çelişiyor; kayıtlar korunuyor."}
        check(current.sentInvoices.none{it!=confirmed&&(it.billitOrderId==id&&it.environment==confirmed.environment||
            it.billitExternalKey==p.key)}){"Billit kimliği başka yerel faturaya bağlı."}
        if(byNumber.isEmpty()){
            check(BillitManager.duplicateWork(current,confirmed.projectName,confirmed.workYear,confirmed.workWeek,confirmed.environment)==null){"Yerel çalışma başka faturaya bağlı; kayıtlar korunuyor."}
            val reference=confirmed.reference.substringBefore('/').trim()
            check(reference.isBlank()||current.billingInvoices.none{it.reference.substringBefore('/').trim().equals(reference,true)}){"Sipariş başka faturaya bağlı."}
            val merged=current.copy(sentInvoices=current.sentInvoices+confirmed)
            Store.save(ctx,linkInvoicedProforma(merged,confirmed,p.subtotal))
        }
        val persisted=Store.load(ctx)
        check(persisted.sentInvoices.count{it==confirmed}==1){"Fatura yerel kayıtta doğrulanamadı."}
        // Clear only AFTER the invoice and its proforma linkage are safely persisted.
        write(ctx,null)
        persisted
    }
    // Only the explicit sandbox recovery UI invokes this after a fresh double lookup.
    fun releaseMissingSandbox(ctx:Context,p:PendingBillitInvoice)=DataFiles.withLock{
        check(read(ctx)==p&&p.orderId==0L&&p.invoice.environment==InvoiceEnvironment.SANDBOX)
        check(Store.load(ctx).sentInvoices.none{it.invoiceNumber.equals(p.invoice.invoiceNumber,true)||it.billitExternalKey==p.key})
        write(ctx,null)
    }
}
