package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import org.robolectric.annotation.GraphicsMode
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeamReceiptReconciliationTest {
    private val ctx:Context get()=ApplicationProvider.getApplicationContext()
    private val project=Project("TEST-1","Synthetic site","Test customer")
    private val projectId="f".repeat(32)
    private val label=TeamProjectKeys.label(project)
    private val photo=byteArrayOf(11,25,32,49,60)
    private val sha=MessageDigest.getInstance("SHA-256").digest(photo).joinToString(""){"%02x".format(it.toInt() and 0xff)}
    private val date="2026-12-04"
    private val week="2026-W49"
    private fun id(c:Char)=c.toString().repeat(32)
    private fun local(c:Char,amount:Double=12.10)=Expense("team_"+id(c),4,label,"Parking",amount,"test.png",date)
    private fun remote(c:Char,status:String="imported")=JSONObject()
        .put("id",id(c)).put("status",status).put("revision",2).put("confirmed",true)
        .put("receiptDate",date).put("amountCents",1210).put("category","Parking").put("projectId",projectId)
        .put("projectLabel",label).put("binding",JSONObject().put("sourceKey",TeamProjectKeys.legacy(project))
            .put("projectId",projectId).put("code",project.code).put("name",project.name).put("customerName",project.customerName))
        .put("photoSha256",sha).put("originalAvailable",true).put("correctionPending",false)
    private fun payload(vararg rows:JSONObject)=JSONObject().put("version",1).put("complete",true).put("receipts",JSONArray(rows.toList()))
    @Before fun seed(){
        ctx.filesDir.listFiles().orEmpty().forEach{it.deleteRecursively()}
        ctx.getSharedPreferences(TeamRestoreGate.PREFS,Context.MODE_PRIVATE).edit().clear().commit()
        Store.save(ctx,Store.defaults().copy(projects=listOf(project),categories=listOf("Parking"),sentInvoices=emptyList(),proformas=emptyList()))
        DataFiles.write(ctx,"receipts/test.png"){it.write(photo)}
    }
    @Test fun comparisonSeparatesMissingCancelledWaitingAndDifferentWithoutMutating(){
        val legacy=local('a').copy(id="team_old")
        val manual=local('a').copy(id="manual")
        val ledger=mapOf(week to listOf(local('a'),local('b',14.0),local('c'),local('d'),legacy,manual))
        ExpenseStore.save(ctx,ledger)
        val report=TeamReceiptReconciliation.compare(ctx,payload(remote('a'),remote('b'),remote('c',"cancelled"),
            remote('e'),remote('f',"approved"),remote('1',"cancelled"),remote('2').put("correctionPending",true)))
        val byId=report.findings.associateBy{it.id}
        val K=TeamReceiptReconciliation.Kind.MATCH
        assertEquals(K,byId.getValue(id('a')).kind)
        assertEquals(TeamReceiptReconciliation.Kind.DIFFERENT,byId.getValue(id('b')).kind)
        assertTrue(byId.getValue(id('b')).detail.contains("Tutar"))
        assertEquals(TeamReceiptReconciliation.Kind.CANCELLED_LOCAL,byId.getValue(id('c')).kind)
        assertEquals(TeamReceiptReconciliation.Kind.MISSING_REMOTE,byId.getValue(id('d')).kind)
        assertEquals(TeamReceiptReconciliation.Kind.MISSING_LOCAL,byId.getValue(id('e')).kind)
        assertEquals(TeamReceiptReconciliation.Kind.WAITING,byId.getValue(id('f')).kind)
        assertEquals(TeamReceiptReconciliation.Kind.CANCELLED,byId.getValue(id('1')).kind)
        assertEquals(TeamReceiptReconciliation.Kind.PENDING,byId.getValue(id('2')).kind)
        assertEquals(TeamReceiptReconciliation.Kind.LEGACY,byId.getValue("team_old").kind)
        assertEquals(1,report.manualCount)
        assertEquals(ledger,ExpenseStore.load(ctx))
        assertArrayEquals(photo,DataFiles.resolve(ctx,"receipts/test.png").readBytes())
    }
    @Test fun exactIdentityAndPhotoAndWeekAreRequired(){
        val ledger=mapOf("2026-W48" to listOf(local('a')))
        ExpenseStore.save(ctx,ledger)
        val r=remote('a').put("photoSha256","0".repeat(64)).put("binding",JSONObject.NULL)
        val issue=TeamReceiptReconciliation.compare(ctx,payload(r)).issues.single()
        assertTrue(issue.detail.contains("Tarih"));assertTrue(issue.detail.contains("Fotoğraf"))
        assertTrue(issue.detail.contains("Proje"))
        assertEquals(ledger,ExpenseStore.load(ctx))
    }
    private fun actualPhoto()=ByteArrayOutputStream().use{out->
        Bitmap.createBitmap(20,20,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,out)
        out.toByteArray()
    }
    private fun photoRow(bytes:ByteArray)=remote('a').put("photoSha256",
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 0xff)})
    private fun restore(row:JSONObject,bytes:ByteArray,read:suspend ()->JSONObject={payload(row)}):String=runBlocking{
        TeamReceiptReconciliation.restoreMissingUsing(ctx,TeamReceiptReconciliation.candidate(row),{},read,{bytes})
    }
    @Test fun explicitMissingRestoreInsertsOnceWithoutChangingPortalOrReleasingRestoreGate(){
        val bytes=actualPhoto();val remote=photoRow(bytes)
        assertThrows(IllegalStateException::class.java){restore(remote,bytes)}
        TeamRestoreGate.pauseBeforeRestore(ctx)
        val finding=TeamReceiptReconciliation.compare(ctx,payload(remote)).issues.single()
        assertNotNull(finding.recovery)
        assertEquals(week,restore(remote,bytes))
        val row=ExpenseStore.load(ctx).getValue(week).single()
        assertEquals("team_"+id('a'),row.id);assertEquals(12.1,row.amount,0.0)
        assertArrayEquals(bytes,DataFiles.resolve(ctx,"receipts/"+row.image).readBytes())
        assertTrue(TeamRestoreGate.paused(ctx))
        assertEquals(TeamReceiptReconciliation.Kind.MATCH,TeamReceiptReconciliation.compare(ctx,payload(remote)).findings.single().kind)
        assertThrows(IllegalStateException::class.java){restore(remote,bytes)}
        assertEquals(1,ExpenseStore.load(ctx).values.flatten().size)
    }
    @Test fun recoveryRefusesChangedServerRowBadPhotoAndDifferentOrphanPhoto(){
        val bytes=actualPhoto();val row=photoRow(bytes)
        TeamRestoreGate.pauseBeforeRestore(ctx)
        var reads=0
        assertThrows(IllegalStateException::class.java){
            restore(row,bytes){reads++;payload(if(reads==1)row else JSONObject(row.toString()).put("revision",3))}
        }
        assertEquals(2,reads)
        assertThrows(IllegalStateException::class.java){restore(row,byteArrayOf(1,2,3))}
        val file="receipts/team_"+id('a')+".png"
        val existing=byteArrayOf(9,8,7)
        DataFiles.write(ctx,file){it.write(existing)}
        assertThrows(IllegalStateException::class.java){restore(row,bytes)}
        assertArrayEquals(existing,DataFiles.resolve(ctx,file).readBytes())
        assertTrue(ExpenseStore.load(ctx).isEmpty())
    }
    @Test fun recoveryRefusesIssuedInvoiceAndPriorDocumentForSamePeriod(){
        val bytes=actualPhoto();val row=photoRow(bytes)
        val initial=Store.load(ctx)
        TeamRestoreGate.pauseBeforeRestore(ctx)
        Store.save(ctx,initial.copy(sentInvoices=listOf(SentInvoice("TEST","04/12/2026","Test customer",label,100.0,
            workYear=2026,workWeek=49,workProjectCode=project.code))))
        assertThrows(IllegalStateException::class.java){restore(row,bytes)}
        Store.save(ctx,initial.copy(proformas=listOf(Proforma("old",label,"04/12/2026",emptyList(),year=2026,week=49))))
        assertThrows(IllegalStateException::class.java){restore(row,bytes)}
        assertTrue(ExpenseStore.load(ctx).isEmpty())
        assertTrue(TeamRestoreGate.paused(ctx))
    }
    private fun cancellationRow()=remote('a',"cancelled").put("revision",3)
    private fun cancellationOperation():JSONObject {
        val worker=id('b')
        val old=JSONObject().put("id",id('a')).put("workerId",worker).put("projectId",projectId)
            .put("receiptDate",date).put("amountCents",1210).put("category","Parking")
            .put("revision",2).put("status","imported").put("photoSha256",sha)
        val change=JSONObject().put("action","cancel").put("revision",2).put("photoSha256",sha)
            .put("reason","Synthetic cancellation")
        val op=JSONObject().put("id",id('d')).put("state","completed").put("original",old).put("change",change)
        val row=cancellationRow().put("workerId",worker).put("amount",12.1)
        return JSONObject().put("correction",op).put("receipt",row).put("photoSha256",sha)
    }
    private fun removalCandidate()=requireNotNull(TeamReceiptReconciliation.compare(ctx,payload(cancellationRow())).issues.single().cancellation)
    private fun remove(candidate:TeamReceiptReconciliation.CancellationCandidate,
        read:suspend ()->JSONObject={payload(cancellationRow())},
        op:suspend ()->JSONObject={cancellationOperation()}):String=runBlocking{
        TeamReceiptReconciliation.removeCancelledUsing(ctx,candidate,{},read,op)
    }
    @Test fun verifiedCancelledReceiptRemovalArchivesExactPriorRowAndNeverDeletesPhoto(){
        val original=local('a')
        ExpenseStore.save(ctx,mapOf(week to listOf(original)))
        val candidate=removalCandidate()
        assertThrows(IllegalStateException::class.java){remove(candidate)}
        TeamRestoreGate.pauseBeforeRestore(ctx)
        assertEquals(week,remove(candidate))
        assertTrue(ExpenseStore.load(ctx).values.flatten().isEmpty())
        assertArrayEquals(photo,DataFiles.resolve(ctx,"receipts/test.png").readBytes())
        val journal=JSONObject(DataFiles.readText(ctx,TeamReceiptCorrection.FILE)!!)
        val record=journal.getJSONArray("restoredCancellations").getJSONObject(0)
        assertEquals(original,expenseFromJson(record.getJSONObject("before").getJSONObject("row")))
        assertEquals(3,record.getInt("revision"))
        TeamReceiptCorrection.validate(ctx)
        assertTrue(TeamRestoreGate.paused(ctx))
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.requireImportAllowed(ctx,original.id)}
        assertThrows(IllegalStateException::class.java){remove(candidate)}
    }
    @Test fun cancelledRemovalRejectsChangedRowAndUnverifiedOperationAndFinancialHistory(){
        val original=local('a')
        ExpenseStore.save(ctx,mapOf(week to listOf(original)))
        TeamRestoreGate.pauseBeforeRestore(ctx)
        val candidate=removalCandidate()
        assertThrows(IllegalStateException::class.java){
            remove(candidate,op={
                val result=cancellationOperation()
                result.getJSONObject("correction").put("state","prepared")
                result
            })
        }
        var reads=0
        assertThrows(IllegalStateException::class.java){
            remove(candidate,read={reads++;payload(cancellationRow().put("revision",if(reads==1)3 else 4))})
        }
        val initial=Store.load(ctx)
        Store.save(ctx,initial.copy(proformas=listOf(Proforma("old",label,date,emptyList(),year=2026,week=49))))
        assertThrows(IllegalStateException::class.java){remove(candidate)}
        Store.save(ctx,initial)
        ExpenseStore.save(ctx,mapOf(week to listOf(original.copy(amount=19.0))))
        assertThrows(IllegalStateException::class.java){remove(candidate)}
        assertNull(TeamReceiptReconciliation.compare(ctx,payload(cancellationRow())).issues.single().cancellation)
        assertEquals(19.0,ExpenseStore.load(ctx).getValue(week).single().amount,0.0)
        assertArrayEquals(photo,DataFiles.resolve(ctx,"receipts/test.png").readBytes())
        assertNull(DataFiles.readText(ctx,TeamReceiptCorrection.FILE))
    }
    @Test fun interruptedRemovalAfterAuthorizationCanRetryWithoutDuplicateHistory(){
        val original=local('a')
        ExpenseStore.save(ctx,mapOf(week to listOf(original)))
        TeamRestoreGate.pauseBeforeRestore(ctx)
        val candidate=removalCandidate()
        TeamReceiptCorrection.rememberRestoredCancellation(ctx,candidate.before,3,id('d'),sha)
        assertEquals(listOf(original),ExpenseStore.load(ctx).getValue(week))
        assertEquals(week,remove(candidate))
        val journal=JSONObject(DataFiles.readText(ctx,TeamReceiptCorrection.FILE)!!)
        assertEquals(1,journal.getJSONArray("restoredCancellations").length())
        assertTrue(ExpenseStore.load(ctx).getValue(week).isEmpty())
        assertArrayEquals(photo,DataFiles.resolve(ctx,"receipts/test.png").readBytes())
    }
    private fun editedRow()=remote('a').put("revision",3).put("amountCents",2450)
        .put("receiptDate","2026-12-07").put("latestCompletedEdit",true)
    private fun editOperation():JSONObject{
        val result=cancellationOperation()
        result.getJSONObject("correction").getJSONObject("change")
            .put("action","edit").put("projectId",projectId).put("amount",24.5)
            .put("receiptDate","2026-12-07").put("category","Parking")
        result.put("receipt",editedRow().put("workerId",id('b')).put("amount",24.5))
        return result
    }
    private fun editCandidate()=requireNotNull(TeamReceiptReconciliation.compare(ctx,payload(editedRow())).issues.single().edit)
    private fun applyEdit(candidate:TeamReceiptReconciliation.EditCandidate,
        op:suspend ()->JSONObject={editOperation()},
        read:suspend ()->JSONObject={payload(editedRow())}):String=runBlocking{
        val binding=TeamReceiptReconciliation.candidate(editedRow()).binding
        TeamReceiptReconciliation.applyCompletedEditUsing(ctx,candidate,{},read,op,{listOf(binding)})
    }
    @Test fun completedEditMovesWeekOnceAndPreservesBothSnapshots(){
        val original=local('a').copy(ocrText="Keep local OCR")
        ExpenseStore.save(ctx,mapOf(week to listOf(original)))
        val candidate=editCandidate()
        assertThrows(IllegalStateException::class.java){applyEdit(candidate)}
        TeamRestoreGate.pauseBeforeRestore(ctx)
        assertEquals("2026-W50",applyEdit(candidate))
        val after=original.copy(day=0,amount=24.5,receiptDate="2026-12-07")
        assertTrue(ExpenseStore.load(ctx).getValue(week).isEmpty())
        assertEquals(listOf(after),ExpenseStore.load(ctx).getValue("2026-W50"))
        val journal=JSONObject(DataFiles.readText(ctx,TeamReceiptCorrection.FILE)!!)
        val history=journal.getJSONArray("restoredEdits").getJSONObject(0)
        assertEquals(original,expenseFromJson(history.getJSONObject("before").getJSONObject("row")))
        assertEquals(after,expenseFromJson(history.getJSONObject("after").getJSONObject("row")))
        TeamReceiptCorrection.validate(ctx)
        assertArrayEquals(photo,DataFiles.resolve(ctx,"receipts/test.png").readBytes())
        assertTrue(TeamRestoreGate.paused(ctx))
        assertThrows(IllegalStateException::class.java){applyEdit(candidate)}
    }
    @Test fun completedEditRejectsWrongPredecessorOrProtectedDestination(){
        val original=local('a')
        ExpenseStore.save(ctx,mapOf(week to listOf(original)))
        TeamRestoreGate.pauseBeforeRestore(ctx)
        val candidate=editCandidate()
        assertThrows(IllegalStateException::class.java){applyEdit(candidate,op={
            editOperation().also{it.getJSONObject("correction").getJSONObject("original").put("amountCents",999)}
        })}
        val initial=Store.load(ctx)
        Store.save(ctx,initial.copy(proformas=listOf(Proforma("existing",label,date,emptyList(),year=2026,week=50))))
        assertThrows(IllegalStateException::class.java){applyEdit(candidate)}
        Store.save(ctx,initial)
        assertThrows(IllegalStateException::class.java){applyEdit(candidate,op={
            editOperation().also{it.getJSONObject("correction").put("state","abandoned")}
        })}
        assertEquals(listOf(original),ExpenseStore.load(ctx).getValue(week))
        assertNull(DataFiles.readText(ctx,TeamReceiptCorrection.FILE))
        assertNull(TeamReceiptReconciliation.compare(ctx,payload(editedRow().put("latestCompletedEdit",false))).issues.single().edit)
    }
    @Test fun duplicateAndIncompleteSnapshotsAreNeverReportedAsClean(){
        ExpenseStore.save(ctx,mapOf(week to listOf(local('a'),local('a'))))
        val report=TeamReceiptReconciliation.compare(ctx,payload(remote('a')))
        assertEquals(TeamReceiptReconciliation.Kind.DUPLICATE,report.issues.single().kind)
        assertThrows(IllegalArgumentException::class.java){
            TeamReceiptReconciliation.compare(ctx,payload(remote('a'),remote('a')))
        }
        assertThrows(IllegalStateException::class.java){
            TeamReceiptReconciliation.compare(ctx,payload(remote('a')).put("complete",false))
        }
    }
}
