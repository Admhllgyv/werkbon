package com.admtechnics.werkbon

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

internal enum class BillitDeliveryStatus(val label:String){
    NOT_SENT("Gönderilmedi"),PENDING("Teslim bekleniyor"),DELIVERED("Teslim edildi"),
    ERROR("Teslim hatası"),SENT_UNVERIFIED("Gönderildi · teslim doğrulanmadı"),UNKNOWN("Teslim durumu bilinmiyor")
}
internal enum class BillitDeliveryChannel(val code:String,val label:String){PEPPOL("Peppol","Peppol"),EMAIL("SMTP","E-posta")}
internal data class BillitDeliverySnapshot(
    val status:BillitDeliveryStatus,val deliveryDate:String,val detail:String,val paid:Boolean?,
    val recipientVat:String,val recipientEmail:String,val canStart:Boolean
){
    fun canSend(channel:BillitDeliveryChannel)=canStart&&(channel==BillitDeliveryChannel.PEPPOL||
        (!recipientVat.startsWith("BE")&&recipientEmail.matches(Regex("[^\\s;,@]+@[^\\s;,@]+\\.[^\\s;,@]+"))))
}

/** Only an exact, previously reconciled ledger record may be delivered or queried. */
internal object BillitDelivery {
    private fun text(row:JSONObject,key:String,max:Int=300)=row.optString(key,"").takeUnless{row.isNull(key)}.orEmpty()
        .replace(Regex("[\\p{Cntrl}]")," ").trim().take(max)
    fun parse(row:JSONObject,invoice:SentInvoice,partyId:String):BillitDeliverySnapshot{
        require(invoice.environment in listOf(InvoiceEnvironment.PRODUCTION,InvoiceEnvironment.SANDBOX))
        require(invoice.billitOrderId in 1..Int.MAX_VALUE.toLong()&&invoice.billitExternalKey==PendingBillitInvoice.key(invoice,partyId))
        require(row.getLong("OrderID")==invoice.billitOrderId&&row.getString("CompanyID")==partyId&&
            row.getString("OrderNumber")==invoice.invoiceNumber&&row.getString("ExternalProviderID")==invoice.billitExternalKey&&
            row.getString("OrderType")=="Invoice"&&row.getString("OrderDirection")=="Income"&&
            row.getString("Currency")=="EUR"&&row.optString("Reference","").trim()==invoice.reference.trim()){"Billit fatura kimliği uyuşmuyor."}
        val customer=row.optJSONObject("CounterParty")?:row.getJSONObject("Customer")
        val vat=customer.getString("VATNumber").filter{it.isLetterOrDigit()}.uppercase(Locale.ROOT)
        require(vat==invoice.workCustomerVat.uppercase(Locale.ROOT))
        val total=row.getDouble("TotalIncl")
        require(total.isFinite()&&abs(total-invoice.amount)<.005){"Billit tutarı değişmiş."}
        val delivered=row.optJSONObject("CurrentDocumentDeliveryDetails")
        val sent=row.opt("IsSent") as? Boolean
        val deliveryFlag=delivered?.opt("IsDocumentDelivered") as? Boolean
        val deliveryCode=delivered?.optString("DocumentDeliveryStatus","").orEmpty()
        val orderCode=row.optString("OrderStatus","")
        // IsSent alone is not delivery proof. Contradictions fail closed.
        val status=when{
            deliveryFlag==true&&deliveryCode=="Delivered"->BillitDeliveryStatus.DELIVERED
            deliveryFlag==false&&deliveryCode=="Pending"->BillitDeliveryStatus.PENDING
            deliveryFlag==false&&deliveryCode=="Error"->BillitDeliveryStatus.ERROR
            !deliveryCode.isBlank()||deliveryFlag==true->BillitDeliveryStatus.UNKNOWN
            sent==true->BillitDeliveryStatus.SENT_UNVERIFIED
            sent==false&&orderCode=="ToSend"->BillitDeliveryStatus.NOT_SENT
            else->BillitDeliveryStatus.UNKNOWN
        }
        val hasDeliveryMetadata=row.has("CurrentDocumentDeliveryDetails")&&!row.isNull("CurrentDocumentDeliveryDetails")&&
            (delivered==null||delivered.length()!=0)
        val messages=row.optJSONArray("Messages")
        // A provider message with any outbound transport means we must inspect instead of sending again.
        val priorTransport=messages?.let{a->(0 until a.length()).any{i->
            val m=a.optJSONObject(i)
            m==null||(m.optString("MessageDirection")=="Outgoing"&&m.optString("TransportType").isNotBlank())
        }}?:(!row.isNull("Messages")&&row.has("Messages"))
        return BillitDeliverySnapshot(status,delivered?.let{text(it,"DocumentDeliveryDate",80)}.orEmpty(),
            delivered?.let{text(it,if(status==BillitDeliveryStatus.ERROR)"DocumentRefusedInfo" else "DocumentDeliveryInfo")}.orEmpty(),
            row.opt("Paid") as? Boolean,vat,text(customer,"Email"),
            invoice.environment==InvoiceEnvironment.PRODUCTION&&status==BillitDeliveryStatus.NOT_SENT&&!hasDeliveryMetadata&&!priorTransport)
    }
    fun read(ctx:Context,state:AppState,invoice:SentInvoice):Pair<BillitLiveConnection,BillitDeliverySnapshot>{
        require(state.sentInvoices.count{it==invoice}==1&&!invoice.testArchived)
        val c=BillitInvoiceTransport.credentials(ctx,state,invoice.environment)
        if(invoice.environment==InvoiceEnvironment.PRODUCTION)BillitLiveReadOnly.verify(c,state)
        val row=BillitLiveReadOnly.get(c,"/v1/orders/"+invoice.billitOrderId,invoice.environment)
        return c to parse(row,invoice,c.partyId)
    }
    fun payload(invoice:SentInvoice,channel:BillitDeliveryChannel):JSONObject{
        require(invoice.environment==InvoiceEnvironment.PRODUCTION&&invoice.billitOrderId in 1..Int.MAX_VALUE.toLong())
        return JSONObject().put("Transporttype",channel.code).put("OrderIDs",JSONArray(listOf(invoice.billitOrderId)))
    }
    /** The caller must obtain explicit per-invoice approval. No retry, no fallback, no sandbox email. */
    fun send(ctx:Context,invoice:SentInvoice,approved:BillitDeliverySnapshot,channel:BillitDeliveryChannel){
        require(approved.canSend(channel))
        val state=Store.load(ctx)
        val (c,fresh)=read(ctx,state,invoice)
        check(fresh==approved&&fresh.canSend(channel)){"Billit teslim bilgisi değişti; tekrar kontrol edin."}
        DataFiles.withLock{
            check(Store.load(ctx)==state){"Yerel fatura kaydı değişti."}
            BillitInvoiceJournal.requireClear(ctx)
            BillitDeliveryAttempt.reserve(ctx,c.partyId,invoice,channel)
        }
        val conn=URL("https://api.billit.be/v1/orders/commands/send").openConnection() as HttpURLConnection
        conn.requestMethod="POST";conn.instanceFollowRedirects=false
        conn.connectTimeout=15000;conn.readTimeout=30000
        conn.setRequestProperty("ApiKey",c.apiKey);conn.setRequestProperty("PartyID",c.partyId)
        conn.setRequestProperty("Content-Type","application/json; charset=UTF-8")
        conn.setRequestProperty("StrictTransportType","true")
        conn.setRequestProperty("Idempotency-Key","ADM-DELIVERY-"+invoice.billitExternalKey)
        conn.doOutput=true
        val bytes=payload(invoice,channel).toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(bytes.size)
        try{
            conn.outputStream.use{it.write(bytes)}
            val status=conn.responseCode
            check(status in 200..299){"Billit gönderim sonucu doğrulanamadı (HTTP $status). Tekrar gönderim yapmayın."}
            // A successful POST is only acceptance of the command, not receipt by customer.
        }finally{conn.disconnect()}
    }
}

/** Device-local, append-only per-order guard. Restoring an older app ZIP cannot erase it.
 * A new device must still inspect the real Billit delivery status; no cross-device guarantee.
 * Never erase on error or timeout; provider-side manual reconciliation is intentional.
 */
internal object BillitDeliveryAttempt{
    private fun file(ctx:Context,partyId:String,invoice:SentInvoice):AtomicFile {
        require(invoice.billitOrderId>0&&partyId.matches(Regex("[1-9][0-9]{0,9}")))
        val hash=MessageDigest.getInstance("SHA-256").digest(("v1|"+invoice.environment.name+"|"+partyId+"|"+invoice.billitOrderId).toByteArray(Charsets.UTF_8))
            .joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
        val dir=File(ctx.noBackupFilesDir,"billit_delivery_attempts").apply{check(mkdirs()||isDirectory)}
        return AtomicFile(File(dir,hash+".json"))
    }
    fun exists(ctx:Context,partyId:String,invoice:SentInvoice):Boolean=DataFiles.withLock{
        val f=file(ctx,partyId,invoice).baseFile
        f.exists()||File(f.path+".bak").exists()||File(f.path+".new").exists()
    }
    fun reserve(ctx:Context,partyId:String,invoice:SentInvoice,channel:BillitDeliveryChannel)=DataFiles.withLock{
        check(!exists(ctx,partyId,invoice)){"Bu fatura için gönderim zaten denenmiş; Billit'ten kontrol edin."}
        val data=JSONObject().put("version",1).put("orderId",invoice.billitOrderId)
            .put("channel",channel.code).put("createdAt",Instant.now().toString()).toString().toByteArray(Charsets.UTF_8)
        val target=file(ctx,partyId,invoice);val out=target.startWrite()
        try{out.write(data);out.flush();out.fd.sync();target.finishWrite(out)}
        catch(e:Exception){target.failWrite(out);throw e}
        check(exists(ctx,partyId,invoice))
    }
}
