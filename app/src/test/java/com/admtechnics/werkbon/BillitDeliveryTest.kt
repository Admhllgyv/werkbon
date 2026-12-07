package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class BillitDeliveryTest{
    private fun invoice(vat:String="NL012345678B01",env:InvoiceEnvironment=InvoiceEnvironment.PRODUCTION):SentInvoice{
        val base=SentInvoice("VF-001","07/12/2026","Synthetic customer","P001 - Site",121.0,"REF",2026,48,"P001",vat,env)
        return base.copy(billitOrderId=73,billitExternalKey=PendingBillitInvoice.key(base,"12"))
    }
    private fun row(inv:SentInvoice)=JSONObject().put("OrderID",inv.billitOrderId).put("CompanyID",12)
        .put("OrderNumber",inv.invoiceNumber).put("ExternalProviderID",inv.billitExternalKey)
        .put("OrderType","Invoice").put("OrderDirection","Income").put("Currency","EUR").put("Reference",inv.reference)
        .put("TotalIncl",inv.amount).put("IsSent",false).put("OrderStatus","ToSend").put("Paid",false)
        .put("Customer",JSONObject().put("VATNumber",inv.workCustomerVat).put("Email","billing@example.test"))
    @Test fun createdAndDeliveredAreDifferentAndStatusDoesNotInventDelivery(){
        val inv=invoice();val r=row(inv)
        val initial=BillitDelivery.parse(r,inv,"12")
        assertEquals(BillitDeliveryStatus.NOT_SENT,initial.status)
        assertTrue(initial.canSend(BillitDeliveryChannel.PEPPOL));assertTrue(initial.canSend(BillitDeliveryChannel.EMAIL))
        r.put("IsSent",true)
        assertEquals(BillitDeliveryStatus.SENT_UNVERIFIED,BillitDelivery.parse(r,inv,"12").status)
        for(code in listOf("Pending","Error","Delivered")){
            r.put("CurrentDocumentDeliveryDetails",JSONObject().put("IsDocumentDelivered",code=="Delivered").put("DocumentDeliveryStatus",code))
            val s=BillitDelivery.parse(r,inv,"12")
            assertEquals(when(code){"Pending"->BillitDeliveryStatus.PENDING;"Error"->BillitDeliveryStatus.ERROR;else->BillitDeliveryStatus.DELIVERED},s.status)
            assertFalse(s.canStart)
        }
        r.put("CurrentDocumentDeliveryDetails",JSONObject().put("IsDocumentDelivered",false).put("DocumentDeliveryStatus","Delivered"))
        assertEquals(BillitDeliveryStatus.UNKNOWN,BillitDelivery.parse(r,inv,"12").status)
    }
    @Test fun strictIdentitySandboxAndRecipientRestrictions(){
        val inv=invoice()
        assertThrows(IllegalArgumentException::class.java){BillitDelivery.parse(row(inv).put("TotalIncl",120),inv,"12")}
        assertThrows(IllegalArgumentException::class.java){BillitDelivery.parse(row(inv).put("CompanyID",13),inv,"12")}
        val be=invoice("BE0123456789")
        assertFalse(BillitDelivery.parse(row(be),be,"12").canSend(BillitDeliveryChannel.EMAIL))
        val test=invoice(env=InvoiceEnvironment.SANDBOX)
        assertFalse(BillitDelivery.parse(row(test),test,"12").canStart)
        assertThrows(IllegalArgumentException::class.java){BillitDelivery.payload(test,BillitDeliveryChannel.EMAIL)}
        val mail=row(inv);mail.getJSONObject("Customer").put("Email","a@example.test;b@example.test")
        assertFalse(BillitDelivery.parse(mail,inv,"12").canSend(BillitDeliveryChannel.EMAIL))
        val command=BillitDelivery.payload(inv,BillitDeliveryChannel.PEPPOL)
        assertEquals("Peppol",command.getString("Transporttype"))
        assertEquals(73L,command.getJSONArray("OrderIDs").getLong(0))
    }
    @Test fun attemptGuardSurvivesOlderLedgerAndPreventsSecondChannel(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        java.io.File(ctx.noBackupFilesDir,"billit_delivery_attempts").deleteRecursively()
        val inv=invoice()
        assertFalse(BillitDeliveryAttempt.exists(ctx,"12",inv))
        BillitDeliveryAttempt.reserve(ctx,"12",inv,BillitDeliveryChannel.PEPPOL)
        assertTrue(BillitDeliveryAttempt.exists(ctx,"12",inv))
        assertThrows(IllegalStateException::class.java){BillitDeliveryAttempt.reserve(ctx,"12",inv,BillitDeliveryChannel.EMAIL)}
        assertTrue(BillitDeliveryAttempt.exists(ctx,"12",inv.copy(invoiceNumber="different")))
        assertFalse(BillitDeliveryAttempt.exists(ctx,"13",inv))
    }
}
