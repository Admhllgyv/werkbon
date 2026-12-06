package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TestArchiveTest {
    private val ctx:Context get()=ApplicationProvider.getApplicationContext()
    private val customer=Customer("Test customer",btw="BE123")
    private val project=Project("TEST","Synthetic project",customer.name)
    private val label="TEST - Synthetic project"
    private val sandbox=SentInvoice("2026W48-01-001","06/12/2026",customer.name,label,372.88,"reference",2026,48,"TEST","BE123",InvoiceEnvironment.SANDBOX)
    private val legacy=sandbox.copy(invoiceNumber="legacy",environment=InvoiceEnvironment.UNKNOWN,workWeek=49)
    private val live=sandbox.copy(invoiceNumber="production",environment=InvoiceEnvironment.PRODUCTION,workWeek=50)
    private val proforma=Proforma("test-pf",label,"06/12/2026",listOf(ProformaItem("Uren",8.0,46.61)),year=2026,week=48,subtotal=372.88,invoiceNumber=sandbox.invoiceNumber,customerVat="BE123")
    private fun state()=Store.defaults().copy(customers=listOf(customer),projects=listOf(project),sentInvoices=listOf(sandbox,legacy,live),
        proformas=listOf(proforma,proforma.copy(id="real-pf",invoiceNumber=live.invoiceNumber)))

    @Test fun archiveHidesOnlyVerifiedSelectionAndRestoresOriginalLedger(){
        val before=state()
        assertThrows(IllegalArgumentException::class.java){changeTestArchive(before,setOf(sandbox.invoiceNumber),emptySet(),true)}
        val archived=changeTestArchive(before,setOf(sandbox.invoiceNumber),setOf(proforma.id),true,true)
        assertEquals(listOf(legacy,live),archived.visibleInvoices)
        assertEquals(listOf("real-pf"),archived.visibleProformas.map{it.id})
        assertEquals(before.sentInvoices.size,archived.sentInvoices.size)
        assertEquals(before.proformas.size,archived.proformas.size)
        assertEquals(sandbox,BillitManager.duplicateWork(archived,label,2026,48)?.copy(testArchived=false))
        assertEquals(before,changeTestArchive(archived,setOf(sandbox.invoiceNumber),setOf(proforma.id),false))
        assertEquals(proforma.invoiceNumber,archived.proformas.first().invoiceNumber)
    }

    @Test fun liveAmbiguousAndUnverifiedLinkedRecordsFailClosed(){
        val before=state()
        for((invoices,documents) in listOf(
            setOf(live.invoiceNumber) to emptySet<String>(),
            emptySet<String>() to setOf(proforma.id),
            emptySet<String>() to setOf("real-pf"),
            setOf("not-present") to emptySet<String>()
        )){
            assertThrows(IllegalArgumentException::class.java){changeTestArchive(before,invoices,documents,true,true)}
        }
        assertThrows(IllegalArgumentException::class.java){
            changeTestArchive(before.copy(sentInvoices=before.sentInvoices+sandbox.copy(invoiceNumber=sandbox.invoiceNumber.lowercase())),
                setOf(sandbox.invoiceNumber),emptySet(),true,true)
        }
        val legacyVerified=changeTestArchive(before,setOf(legacy.invoiceNumber),emptySet(),true,true)
        assertEquals(InvoiceEnvironment.UNKNOWN,legacyVerified.sentInvoices.single{it.invoiceNumber==legacy.invoiceNumber}.environment)
        assertTrue(legacyVerified.sentInvoices.single{it.invoiceNumber==legacy.invoiceNumber}.testArchived)
    }

    @Test fun unknownLegacyEnvironmentDoesNotAutomaticallyArchiveAndBadFlagIsRejected(){
        Store.save(ctx,state())
        val raw=JSONObject(DataFiles.readText(ctx,"werkbon_data.json")!!)
        val invoice=raw.getJSONArray("sentInvoices").getJSONObject(0)
        invoice.remove("environment");invoice.remove("testArchived")
        raw.getJSONArray("proformas").getJSONObject(0).remove("testArchived")
        DataFiles.writeText(ctx,"werkbon_data.json",raw.toString())
        val loaded=Store.load(ctx)
        assertEquals(InvoiceEnvironment.UNKNOWN,loaded.sentInvoices.first().environment)
        assertFalse(loaded.sentInvoices.first().testArchived)
        assertFalse(loaded.proformas.first().testArchived)
        invoice.put("testArchived","true")
        DataFiles.writeText(ctx,"werkbon_data.json",raw.toString())
        assertThrows(IllegalArgumentException::class.java){Store.load(ctx)}
    }

    @Test fun archivedPdfAndFinancialRecordsSurviveBackupAndRestore(){
        ctx.filesDir.listFiles().orEmpty().forEach{it.deleteRecursively()}
        val before=state()
        Store.save(ctx,before)
        WeekStore.save(ctx,emptyMap())
        ExpenseStore.save(ctx,emptyMap())
        val source=File(ctx.filesDir,"test-archive.pdf").apply{writeText("%PDF-1.4\nSynthetic immutable PDF\n%%EOF")}
        val doc=DocumentStore.record(ctx,DocumentType.PROFORMA,project.code,label,2026,48,source,proforma.id)
        val workDoc=DocumentStore.record(ctx,DocumentType.WERKBON,project.code,label,2026,48,source,proforma.id)
        val changed=changeTestArchive(before,setOf(sandbox.invoiceNumber),setOf(proforma.id),true,true)
        Store.save(ctx,changed)
        assertEquals(changed,Store.load(ctx))
        assertEquals(listOf(workDoc),visibleProjectDocuments(changed,listOf(doc,workDoc)))
        assertNotNull(originalProformaPdf(ctx,proforma))
        val snapshot=BackupManager.createBackup(ctx)
        Store.save(ctx,before)
        BackupManager.restoreData(ctx,snapshot)
        assertEquals(changed,Store.load(ctx))
        assertEquals(listOf(doc,workDoc),DocumentStore.load(ctx))
        assertArrayEquals(source.readBytes(),originalProformaPdf(ctx,proforma)!!.readBytes())
    }
}
