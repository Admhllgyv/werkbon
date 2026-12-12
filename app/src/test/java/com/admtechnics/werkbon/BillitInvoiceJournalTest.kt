package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class BillitInvoiceJournalTest{
    private val ctx:Context get()=ApplicationProvider.getApplicationContext()
    private val invoice=SentInvoice("2026W48-01-001","03/12/2026","Synthetic","P001 - Site",121.0,"BE000001 / P001",2026,48,"P001","BE0123456789",InvoiceEnvironment.SANDBOX)
    private fun pending()=PendingBillitInvoice.create(invoice,"12",100.0)
    private fun order(p:PendingBillitInvoice)=JSONObject().put("OrderID",5).put("CompanyID",12)
        .put("OrderNumber",p.invoice.invoiceNumber).put("OrderType","Invoice").put("OrderDirection","Income")
        .put("ExternalProviderID",p.key).put("Currency","EUR").put("Reference",p.invoice.reference)
        .put("TotalExcl",100.0).put("TotalIncl",121.0).put("CounterParty",JSONObject().put("VATNumber","BE0123456789"))
    @Before fun seed(){
        ctx.filesDir.listFiles().orEmpty().forEach{it.deleteRecursively()}
        Store.save(ctx,Store.defaults().copy(customers=listOf(Customer("Synthetic",btw="BE0123456789")),
            projects=listOf(Project("P001","Site","Synthetic")),sentInvoices=emptyList(),proformas=emptyList(),
            billitApiKey="synthetic-key",billitPartyId="12"))
    }
    @Test fun verifiedSandboxWithdrawalReopensOnlyThatPeriodAndKeepsEvidence() {
        val original=invoice.copy(billitOrderId=5,billitExternalKey=pending().key)
        val state=Store.load(ctx).copy(sentInvoices=listOf(original))
        val connection=BillitLiveConnection("test-key","12")
        val response=JSONObject().put("Items",org.json.JSONArray())
        var calls=0
        SandboxInvoiceWithdrawal.verifyAbsent(connection,state,original){_,_,environment->
            assertEquals(InvoiceEnvironment.SANDBOX,environment)
            calls++
            response
        }
        assertEquals(2,calls)
        assertThrows(IllegalArgumentException::class.java){
            SandboxInvoiceWithdrawal.verifyAbsent(BillitLiveConnection("test-key","13"),state,original){_,_,_->error("Unexpected request")}
        }
        assertThrows(IllegalStateException::class.java){
            SandboxInvoiceWithdrawal.verifyAbsent(connection,state,original){_,_,_->
                JSONObject().put("Items",org.json.JSONArray().put(order(pending())))
            }
        }
        val released=SandboxInvoiceWithdrawal.release(state,original)
        Store.save(ctx,released)
        assertEquals(listOf(original),Store.load(ctx).sentInvoices)
        assertNull(BillitManager.duplicateWork(Store.load(ctx),original.projectName,2026,48))
        TeamImport.checkInvoice(Store.load(ctx),original.projectName,java.time.LocalDate.of(2026,11,23))
        assertFalse(SandboxInvoiceWithdrawal.available(released,original))
        assertFalse(SandboxInvoiceWithdrawal.available(state,original.copy(environment=InvoiceEnvironment.PRODUCTION)))
        assertNotEquals(pending().key,PendingBillitInvoice.key(invoice.copy(sandboxReplacement=true),"12"))
    }

    @Test fun aPreviousSandboxReleaseDoesNotBlockAnotherOriginalPeriod(){
        val first=invoice.copy(billitOrderId=5,billitExternalKey=pending().key)
        val secondBase=invoice.copy(invoiceNumber="2026W49-01-002",workWeek=49)
        val second=secondBase.copy(billitOrderId=6,billitExternalKey=PendingBillitInvoice.key(secondBase,"12"),testArchived=true)
        val oldProforma=Proforma("original",second.projectName,second.date,emptyList(),year=2026,week=49,
            subtotal=100.0,invoiceNumber=second.invoiceNumber,customerVat=second.workCustomerVat)
        Store.save(ctx,Store.load(ctx).copy(sentInvoices=listOf(first,second),proformas=listOf(oldProforma)))
        val file="werkbon_data.json"
        val legacy=JSONObject(DataFiles.readText(ctx,file)!!).apply{
            remove("releasedSandboxInvoices")
            put("releasedSandboxInvoice",first.invoiceNumber)
        }
        DataFiles.writeText(ctx,file,legacy.toString())
        val migrated=Store.load(ctx)
        assertTrue(migrated.isReleasedSandboxInvoice(first))
        assertEquals(second,BillitManager.duplicateWork(migrated,second.projectName,2026,49))
        assertTrue(SandboxInvoiceWithdrawal.available(migrated,second))
        assertFalse(SandboxInvoiceWithdrawal.available(migrated,second.copy(sandboxReplacement=true)))
        val released=SandboxInvoiceWithdrawal.release(migrated,second)
        Store.save(ctx,released)
        val saved=Store.load(ctx)
        assertEquals(setOf(first.invoiceNumber,second.invoiceNumber),saved.releasedSandboxInvoices)
        assertEquals(listOf(first,second),saved.sentInvoices)
        assertEquals(listOf(oldProforma),saved.proformas)
        assertTrue(saved.isReleasedSandboxProforma(oldProforma))
        assertNull(BillitManager.duplicateWork(saved,second.projectName,2026,49))
        TeamImport.checkInvoice(saved,second.projectName,java.time.LocalDate.of(2026,11,30))
        val row=WorkEntry(0,second.projectName,"Synthetic worker",420,30,960)
        val plan=WeeklyFinance.plan(saved,2026,49,listOf(row),emptyList())
        val regenerated=WeeklyFinance.refresh(saved,plan).state
        assertTrue(regenerated.proformas.any{it.id!="original"&&it.week==49&&it.invoiceNumber.isBlank()})
    }

    @Test fun verifiedBatchClearsOnlyTestHistoryAndRebuildsBothWeeksFromActualRows(){
        val projects=(1..7).map{Project("P00"+it,"Synthetic site "+it,"Synthetic")}
        fun work(index:Int)=WorkEntry(0,TeamProjectKeys.label(projects[index]),"Synthetic worker",420,30,960)
        val sandboxBase=invoice.copy(invoiceNumber="2026W49-01-002",workWeek=49,projectName=work(0).project)
        val sandbox=sandboxBase.copy(billitOrderId=8,billitExternalKey=PendingBillitInvoice.key(sandboxBase,"12"))
        val live=sandbox.copy(invoiceNumber="2026W50-01-003",workWeek=50,projectName=work(6).project,
            workProjectCode=projects[6].code,environment=InvoiceEnvironment.PRODUCTION)
        val old=Proforma("retained-test-original",sandbox.projectName,sandbox.date,emptyList(),year=2026,week=49,
            subtotal=100.0,invoiceNumber=sandbox.invoiceNumber,customerVat=sandbox.workCustomerVat)
        val state=Store.load(ctx).copy(projects=projects,sentInvoices=listOf(sandbox,live),proformas=listOf(old))
        val periods=SandboxReset.periods(2026,50)
        val data=mapOf("2026-W49" to (0..5).map(::work),"2026-W50" to listOf(work(0),work(1),work(6)))
        val reloaded=SandboxReset.apply(state,listOf(sandbox),periods,data,emptyMap())
        Store.save(ctx,reloaded)
        val result=Store.load(ctx)
        assertEquals(listOf(live),result.visibleInvoices)
        assertTrue(result.isClearedSandboxInvoice(sandbox))
        assertEquals(listOf(sandbox,live),result.sentInvoices)
        assertTrue(old in result.proformas)
        assertFalse(old in result.visibleProformas)
        assertEquals(6,result.visibleProformas.count{it.week==49})
        assertEquals(2,result.visibleProformas.count{it.week==50})
        assertEquals(live,BillitManager.duplicateWork(result,live.projectName,2026,50))
    }

    @Test fun legacySandboxRecoveryRestoresDraftsWithoutDroppingProductionProtection(){
        val legacy=invoice.copy(invoiceNumber="2026W49-01-003",workYear=0,workWeek=0,
            workProjectCode="",workCustomerVat="",environment=InvoiceEnvironment.UNKNOWN)
        val outside=legacy.copy(invoiceNumber="2026W48-01-004")
        val verifiedLive=legacy.copy(invoiceNumber="2026W50-01-005",environment=InvoiceEnvironment.PRODUCTION)
        val state=Store.load(ctx).copy(sentInvoices=listOf(legacy,outside,verifiedLive))
        val periods=SandboxReset.periods(2026,50)
        assertEquals(listOf(legacy),SandboxReset.legacyCandidates(state,periods))
        val dryRun=SandboxReset.legacyAbsent(BillitLiveConnection("test-key","12"),legacy){_,path,environment->
            assertEquals(InvoiceEnvironment.SANDBOX,environment)
            assertTrue(path.contains("OrderNumber"))
            assertTrue(path.contains(legacy.invoiceNumber))
            JSONObject().put("Items",org.json.JSONArray())
        }
        assertTrue(dryRun)
        val stale=WorkEntry(0,legacy.projectName,"Synthetic worker",420,30,960)
        val updated=SandboxReset.apply(state,emptyList(),periods,
            mapOf("2026-W49" to listOf(stale),"2026-W50" to listOf(stale)),emptyMap(),listOf(legacy))
        Store.save(ctx,updated)
        val restored=Store.load(ctx)
        assertEquals(listOf(outside,verifiedLive),restored.visibleInvoices)
        assertEquals(1,restored.visibleProformas.count{it.week==49})
        assertEquals(0,restored.visibleProformas.count{it.week==50})
        assertNull(BillitManager.duplicateWork(restored,legacy.projectName,2026,49))
        assertEquals(legacy,BillitManager.duplicateWork(restored,legacy.projectName,2026,49,InvoiceEnvironment.PRODUCTION))
        assertEquals(verifiedLive,BillitManager.duplicateWork(restored,legacy.projectName,2026,50))
    }

    @Test fun reservationSurvivesProcessBoundaryAndCannotBeReplaced(){
        val p=pending();BillitInvoiceJournal.reserve(ctx,p)
        assertEquals(p,BillitInvoiceJournal.read(ctx))
        assertFalse(DataFiles.readText(ctx,BillitInvoiceJournal.FILE)!!.contains("synthetic-key"))
        assertThrows(IllegalStateException::class.java){BillitInvoiceJournal.reserve(ctx,p)}
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.beginInvoice(ctx)}
        val accepted=BillitInvoiceJournal.acknowledge(ctx,p,5)
        assertEquals(5L,BillitInvoiceJournal.read(ctx)!!.orderId)
        assertThrows(IllegalStateException::class.java){BillitInvoiceJournal.releaseMissingSandbox(ctx,accepted)}
    }
    @Test fun mismatchedAccountOrderVatOrAmountNeverCompletes(){
        val p=pending();BillitInvoiceJournal.reserve(ctx,p)
        for(change in listOf("CompanyID" to 13,"OrderNumber" to "other","ExternalProviderID" to "other","TotalIncl" to 120,"Currency" to "USD","Reference" to "other")){
            assertThrows(IllegalArgumentException::class.java){BillitInvoiceJournal.complete(ctx,p,order(p).put(change.first,change.second))}
        }
        assertThrows(IllegalArgumentException::class.java){BillitInvoiceJournal.complete(ctx,p,order(p).put("CounterParty",JSONObject().put("VATNumber","NL012345678B01")))}
        assertEquals(p,BillitInvoiceJournal.read(ctx));assertTrue(Store.load(ctx).sentInvoices.isEmpty())
        val result=BillitInvoiceJournal.complete(ctx,p,order(p))
        val row=result.sentInvoices.single()
        assertEquals(5L,row.billitOrderId);assertEquals(p.key,row.billitExternalKey)
        assertEquals(result,Store.load(ctx));assertNull(BillitInvoiceJournal.read(ctx))
        assertThrows(IllegalStateException::class.java){BillitInvoiceJournal.reserve(ctx,p)}
    }
    @Test fun keyIsStableAcrossInvoiceNumberChangesAndDistinctAcrossEnvironmentAndPeriod(){
        val p=pending()
        assertEquals(p.key,PendingBillitInvoice.create(invoice.copy(invoiceNumber="another"),"12",100.0).key)
        assertNotEquals(p.key,PendingBillitInvoice.create(invoice.copy(environment=InvoiceEnvironment.PRODUCTION),"12",100.0).key)
        assertNotEquals(p.key,PendingBillitInvoice.create(invoice.copy(workWeek=49),"12",100.0).key)
        assertNotEquals(p.key,PendingBillitInvoice.create(invoice,"13",100.0).key)
        assertEquals(123L,BillitInvoiceTransport.parseCreatedId("123\n"))
        assertThrows(IllegalStateException::class.java){BillitInvoiceTransport.parseCreatedId("{}")}
        assertThrows(IllegalArgumentException::class.java){BillitInvoiceTransport.parseCreatedId("0")}
    }
    @Test fun backupCarriesUnresolvedIntentAndOlderRestoreCannotEraseIt(){
        val older=BackupManager.createBackup(ctx)
        val p=pending();BillitInvoiceJournal.reserve(ctx,p)
        val newer=BackupManager.createBackup(ctx)
        ZipFile(newer).use{zip->assertNotNull(zip.getEntry("payload/"+BillitInvoiceJournal.FILE))}
        assertThrows(IllegalStateException::class.java){BackupManager.restoreData(ctx,older)}
        assertEquals(p,BillitInvoiceJournal.read(ctx))
        BillitInvoiceJournal.complete(ctx,p,order(p))
        BackupManager.restoreData(ctx,newer)
        assertEquals(p,BillitInvoiceJournal.read(ctx))
        assertTrue(Store.load(ctx).sentInvoices.isEmpty())
        BillitInvoiceJournal.complete(ctx,p,order(p))
        assertEquals(1,Store.load(ctx).sentInvoices.size)
    }
}
