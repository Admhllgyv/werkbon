package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream

/** No customer delivery here. Fixed hosts, an idempotency key, exact lookup and full order validation. */
internal object BillitInvoiceTransport {
    fun credentials(ctx:Context,state:AppState,environment:InvoiceEnvironment):BillitLiveConnection=when(environment){
        InvoiceEnvironment.SANDBOX->BillitLiveConnection(state.billitApiKey.trim(),state.billitPartyId.trim())
        InvoiceEnvironment.PRODUCTION->BillitLiveCredentials.load(ctx)?:error("Önce Ayarlar'da canlı Billit hesabını doğrulayın.")
        else->error("Billit ortamı doğrulanamadı.")
    }
    fun connection(ctx:Context,state:AppState,p:PendingBillitInvoice):BillitLiveConnection{
        val c=credentials(ctx,state,p.invoice.environment)
        require(c.partyId==p.partyId){"İşlemin ait olduğu Billit Party ID kullanılmalı."}
        if(p.invoice.environment==InvoiceEnvironment.PRODUCTION)BillitLiveReadOnly.verify(c,state)
        return c
    }
    fun find(c:BillitLiveConnection,p:PendingBillitInvoice):JSONObject?{
        if(p.orderId>0)return detail(c,p,p.orderId)
        fun lookup(property:String,value:String)=BillitLiveReadOnly.orders(
            BillitLiveReadOnly.get(c,BillitLiveReadOnly.filterPath(property,value),p.invoice.environment),property,value)
        val byKey=lookup("ExternalProviderID",p.key)
        val byNumber=lookup("OrderNumber",p.invoice.invoiceNumber)
        val byReference=if(p.invoice.reference.isBlank())emptyList() else lookup("Reference",p.invoice.reference.trim())
        val ids=(byKey+byNumber+byReference).map{it.id}.distinct()
        if(ids.isEmpty())return null
        require(ids.size==1){"Birden fazla Billit kaydı bulundu; tekrar gönderim engellendi."}
        return detail(c,p,ids.single())
    }
    fun detail(c:BillitLiveConnection,p:PendingBillitInvoice,id:Long):JSONObject{
        require(c.partyId==p.partyId&&id in 1..Int.MAX_VALUE.toLong())
        val row=BillitLiveReadOnly.get(c,"/v1/orders/$id",p.invoice.environment)
        require(p.verifiedId(row)==id)
        return row
    }
    fun parseCreatedId(body:String):Long {
        val id=body.trim().toLongOrNull()?:error("Billit belge kimliği okunamadı.")
        require(id in 1..Int.MAX_VALUE.toLong()){"Billit belge kimliği geçersiz."}
        return id
    }
    fun postInvoice(c:BillitLiveConnection,p:PendingBillitInvoice,payload:JSONObject,
        productionApproved:Boolean,approvedPartyId:String):Long{
        BillitCreationGate.validate(p.invoice.environment,p.invoice.invoiceNumber,p.invoice.workYear,p.invoice.workWeek,
            productionApproved,c.partyId,approvedPartyId)
        require(c.partyId==p.partyId&&p.orderId==0L)
        require(payload.getString("OrderNumber")==p.invoice.invoiceNumber&&payload.getString("ExternalProviderID")==p.key)
        require(payload.getString("OrderType")=="Invoice"&&payload.getString("OrderDirection")=="Income")
        require(!payload.optBoolean("IsSent",false)){"Teslim işlemi fatura oluşturmadan ayrıdır."}
        val conn=URL(BillitCreationGate.host(p.invoice.environment)+"/v1/orders").openConnection() as HttpURLConnection
        conn.requestMethod="POST";conn.instanceFollowRedirects=false
        conn.connectTimeout=15000;conn.readTimeout=30000
        conn.setRequestProperty("ApiKey",c.apiKey);conn.setRequestProperty("PartyID",c.partyId)
        conn.setRequestProperty("Idempotency-Key",p.key)
        conn.setRequestProperty("Content-Type","application/json; charset=UTF-8");conn.setRequestProperty("Accept","application/json")
        conn.doOutput=true
        val bytes=payload.toString().toByteArray(Charsets.UTF_8);conn.setFixedLengthStreamingMode(bytes.size)
        try{
            conn.outputStream.use{it.write(bytes)}
            val status=conn.responseCode
            require(status in 200..299){"Billit işlemi doğrulanamadı (HTTP $status). Önce mevcut faturayı kontrol edin."}
            val out=ByteArrayOutputStream()
            conn.inputStream.use{input->
                val chunk=ByteArray(128)
                while(true){val n=input.read(chunk);if(n<0)break;require(out.size()+n<=1024);out.write(chunk,0,n)}
            }
            return parseCreatedId(out.toString("UTF-8"))
        }finally{conn.disconnect()}
    }
}
