package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/** Actual PDF bytes -> production PDFBox reader -> candidate -> final review.
 * Only the read-only mailbox boundary is synthetic; no provider credentials,
 * network calls, real order documents or invoice writes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class BestellingInboxIntegrationTest {
    private val ctx get()=ApplicationProvider.getApplicationContext<Context>()
    private val project=Project("E123456","Synthetic site","Synthetic BE")
    private val otherProject=Project("E123457","Other site","Synthetic NL")
    private fun customer(name:String,vat:String)=Customer(name,btw=vat,
        workflow=CustomerWorkflow(bestellingRequired=true,bestellingMailTracking=true))
    private val be=customer("Synthetic BE","BE0000000000")
    private val nl=customer("Synthetic NL","NL000000000B00")
    private val record=Proforma("p1",TeamProjectKeys.label(project),"01/12/2026",emptyList(),year=2026,week=48,
        subtotal=1234.56,customerVat=be.btw)
    private fun state()=Store.defaults().copy(customers=listOf(be,nl),projects=listOf(project,otherProject),
        proformas=listOf(record),sentInvoices=emptyList())
    private val names=listOf(be.name,nl.name)
    private fun pdf(order:String="BE000001",code:String=project.code,extra:String="Synthetic document"):ByteArray {
        PDFBoxResourceLoader.init(ctx)
        return PDDocument().use{doc->
            val page=PDPage();doc.addPage(page)
            PDPageContentStream(doc,page).use{content->
                content.beginText()
                content.setFont(PDType1Font.HELVETICA,12f)
                content.newLineAtOffset(45f,730f)
                for(line in listOf("Bestellingsnr: $order / $code","Werk week 48 / 2026","Totaalbedrag: € 1.234,56",extra)){
                    content.showText(line);content.newLineAtOffset(0f,-18f)
                }
                content.endText()
            }
            ByteArrayOutputStream().use{out->doc.save(out);out.toByteArray()}
        }
    }
    private fun scan(files:Map<String,ByteArray>,truncated:Boolean=false)=JSONObject()
        .put("configured",true).put("truncated",truncated).put("candidates",JSONArray(files.map{(id,bytes)->
            JSONObject().put("messageId",id).put("partId","1").put("filename","Bestelling.pdf")
                .put("receivedAt","2026-12-07T08:00:00Z").put("sender","orders@example.test")
                .put("customerNames",JSONArray(names)).put("subject","Synthetic").put("size",bytes.size)
        }))
    private suspend fun load(files:Map<String,ByteArray>,truncated:Boolean=false,prior:BestellingInbox.Snapshot=BestellingInbox.Snapshot(),
        onRead:()->Unit={}):BestellingInbox.Snapshot =
        BestellingInbox.readScan(ctx,names,scan(files,truncated),prior){source->
            onRead();files.getValue(source.messageId)
        }
    @Test fun realPdfExtractionAndFreshReadKeepExactBeNlIdentity()=runBlocking{
        val files=linkedMapOf("one" to pdf(),"two" to pdf("BE000002",otherProject.code))
        val old=load(files)
        val selected=BestellingInbox.reviewMatches(state(),old).single{it.ready}
        assertEquals(record,selected.proforma)
        assertEquals(Bestelling("BE000001",project.code,48,1234.56,2026),selected.candidate.order)
        assertEquals(BestellingInbox.digest(files.getValue("one")),selected.candidate.pdfSha256)
        var reads=0
        load(files,prior=old,onRead={reads++})
        assertEquals(0,reads)
        val fresh=BestellingInbox.verifyFreshUsing(selected,{state()},old){
            load(files,onRead={reads++})
        }
        assertEquals(2,reads)
        assertEquals(selected,BestellingInbox.requireMatchingReview(state(),fresh,selected))
        assertFalse(BestellingInbox.reviewMatches(state().copy(proformas=listOf(record.copy(customerVat=nl.btw))),fresh).any{it.ready})
        Unit
    }
    @Test fun finalGateRejectsChangedBytesNewConflictingOrderUnreadableOrMissingScan()=runBlocking{
        val bytes=pdf();val files=linkedMapOf("one" to bytes)
        val old=load(files)
        val selected=BestellingInbox.reviewMatches(state(),old).single{it.ready}
        suspend fun rejected(next:Map<String,ByteArray>,truncated:Boolean=false){
            try{
                BestellingInbox.verifyFreshUsing(selected,{state()},old){load(next,truncated)}
                fail("Changed or incomplete mailbox passed final review")
            }catch(e:IllegalStateException){assertTrue(e.message.orEmpty().contains("Bestelling"))}
        }
        rejected(linkedMapOf("one" to pdf(extra="Changed document")))
        rejected(linkedMapOf("one" to bytes,"two" to pdf("BE000002")))
        rejected(linkedMapOf("one" to bytes,"broken" to byteArrayOf(1,2,3)))
        rejected(emptyMap())
        rejected(files,truncated=true)
        var latest=state()
        try{
            BestellingInbox.verifyFreshUsing(selected,{latest},old){
                latest=latest.copy(proformas=listOf(record.copy(subtotal=1234.57)))
                load(files)
            }
            fail("Changed proforma passed final review")
        }catch(e:IllegalStateException){assertTrue(e.message.orEmpty().contains("Bestelling"))}
        assertTrue(BestellingInbox.reviewMatches(state(),old).single().ready)
        Unit
    }
}
