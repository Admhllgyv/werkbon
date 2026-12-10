package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate

/** No real portal, credentials, invoices or production data. The same Android
 * state machine, atomic ledger and journal files used by Werkbon are exercised. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TeamReceiptRecoveryTest {
    private val ctx:Context get()=ApplicationProvider.getApplicationContext()
    private val project=Project("TEST-1","Synthetic site","Test customer","Test city")
    private val receiptId="a".repeat(32)
    private val workerId="b".repeat(32)
    private val projectId="c".repeat(32)
    private val operationId="d".repeat(32)
    private val url="https://team.example.test"
    private val image="team_$receiptId.png"
    private val photo=byteArrayOf(11,25,32,49,60)
    private val sha=MessageDigest.getInstance("SHA-256").digest(photo).joinToString(""){"%02x".format(it.toInt() and 0xff)}
    private val date=LocalDate.parse("2026-12-04")
    private val original=Expense("team_$receiptId",4,TeamProjectKeys.label(project),"Parking",12.10,image,date.toString(),"Synthetic OCR")
    private val before=TeamReceiptCorrection.Located(date,original)
    private val replacement=original.copy(amount=19.45,receiptDate="2026-12-07")
    private val moved=replacement.copy(day=0)
    private val afterKey=TeamImport.weekKey(LocalDate.parse(replacement.receiptDate))
    @Before fun seed(){
        ctx.filesDir.listFiles().orEmpty().forEach{it.deleteRecursively()}
        ctx.cacheDir.listFiles().orEmpty().forEach{it.deleteRecursively()}
        ctx.getSharedPreferences(TeamRestoreGate.PREFS,Context.MODE_PRIVATE).edit().clear().commit()
        Store.save(ctx,Store.defaults().copy(projects=listOf(project),categories=listOf("Parking"),sentInvoices=emptyList()))
        WeekStore.save(ctx,emptyMap())
        ExpenseStore.save(ctx,mapOf(before.key to listOf(original)))
        DataFiles.write(ctx,"receipts/$image"){it.write(photo)}
    }

    private inner class Portal:TeamReceiptCorrection.Transport {
        override val url=this@TeamReceiptRecoveryTest.url
        var connected=true
        var losePrepare=false
        var loseComplete=false
        var loseAbandon=false
        var badCompletePhoto=false
        var blockReason:String?=null
        var state="none"
        var prepares=0
        var completes=0
        var abandons=0
        val calls=mutableListOf<Pair<String,String>>()
        private var request:JSONObject?=null
        private var row=JSONObject().put("id",receiptId).put("workerId",workerId).put("projectId",projectId)
            .put("receiptDate",date.toString()).put("amount",original.amount).put("category",original.category)
            .put("revision",2).put("status","imported").put("confirmed",true)
        private val old=JSONObject().put("id",receiptId).put("workerId",workerId).put("projectId",projectId)
            .put("receiptDate",date.toString()).put("amountCents",1210).put("category",original.category)
            .put("revision",2).put("status","imported").put("photoSha256",sha)
        override fun requireCurrent(){check(connected){"Synthetic disconnected session"}}
        private fun op()=JSONObject().put("id",operationId).put("state",state).put("original",old)
            .put("change",requireNotNull(request))
        private fun response()=JSONObject().put("correction",op()).put("receipt",row).put("photoSha256",sha)
        private fun copy(value:JSONObject)=JSONObject(value.toString())
        override suspend fun json(path:String,method:String,body:JSONObject?):JSONObject {
            requireCurrent()
            calls.add(method to path)
            val root="/api/admin/receipts/$receiptId"
            return when(method to path){
                "GET" to "/api/admin/apk-project-links" -> JSONObject().put("links",JSONArray().put(
                    JSONObject().put("sourceKey",TeamProjectKeys.legacy(project)).put("projectId",projectId)
                        .put("code",project.code).put("name",project.name).put("customerName",project.customerName)))
                "GET" to "$root/werkbon" -> copy(JSONObject().put("receipt",row).put("photoSha256",sha)
                    .put("correction",if(state=="prepared")op() else JSONObject.NULL)
                    .put("blockedReason",blockReason?:JSONObject.NULL))
                "POST" to "$root/prepare-correction" -> {
                    prepares++
                    val payload=requireNotNull(body)
                    if(request==null){request=copy(payload);state="prepared"}
                    else check(request.toString()==payload.toString())
                    check(state=="prepared"||state=="completed")
                    if(losePrepare){losePrepare=false;throw IOException("Lost prepare reply")}
                    copy(JSONObject().put("correction",op()))
                }
                "POST" to "/api/admin/receipt-corrections/$operationId/complete" -> {
                    completes++
                    check(body?.getInt("revision")==2&&state in setOf("prepared","completed"))
                    if(state=="prepared"){
                        val change=requireNotNull(request)
                        if(change.getString("action")=="edit"){
                            row.put("amount",change.getDouble("amount")).put("receiptDate",change.getString("receiptDate"))
                                .put("category",change.getString("category")).put("projectId",change.getString("projectId"))
                        }else row.put("status","cancelled")
                        row.put("revision",3)
                        state="completed"
                    }
                    if(loseComplete){loseComplete=false;throw IOException("Lost complete reply")}
                    copy(response().also{if(badCompletePhoto)it.put("photoSha256","0".repeat(64))})
                }
                "POST" to "$root/abandon-correction" -> {
                    abandons++
                    check(state!="completed"&&request.toString()==body.toString())
                    state="abandoned";row.put("revision",3)
                    if(loseAbandon){loseAbandon=false;throw IOException("Lost abandon reply")}
                    copy(response())
                }
                "GET" to "$root/corrections/2" -> {check(state!="none");copy(response())}
                else -> error("Unexpected synthetic request: $method $path")
            }
        }
    }
    private fun rows()=ExpenseStore.load(ctx).values.flatten()
    private fun assertOriginalPhoto(){assertArrayEquals(photo,File(receiptsDir(ctx),image).readBytes())}
    private fun resume(portal:Portal):Boolean=runBlocking{TeamReceiptCorrection.resumeUsing(ctx,portal)}
    private fun verify(portal:Portal):Boolean=runBlocking{TeamReceiptCorrection.verifyRestoredUsing(ctx,portal)}
    private fun snapshot(name:String)=File(ctx.cacheDir,name).also{BackupArchive.create(ctx,it,"synthetic",1)}

    @Test fun importedReceiptEditIsSavedWithoutSessionAndRetriedAfterReconnect(){
        val portal=Portal()
        runBlocking{TeamReceiptCorrection.changeFromWerkbon(ctx,before,replacement)}
        assertEquals(listOf(moved),rows())
        assertTrue(portal.calls.isEmpty())
        assertTrue(TeamReceiptCorrection.pending(ctx))
        assertFalse(TeamReceiptCorrection.canDiscardQueued(ctx))
        assertFalse(TeamReceiptCorrection.canAbandon(ctx))
        TeamCorrectionSync.requireLocalDraftStable(ctx)
        TeamCorrectionSync.requireWerkbonReadable(ctx,afterKey,moved.project)

        portal.connected=false
        assertThrows(IllegalStateException::class.java){resume(portal)}
        assertEquals(listOf(moved),rows())
        portal.connected=true
        portal.loseComplete=true
        assertThrows(IOException::class.java){resume(portal)}
        assertEquals(listOf(moved),rows())
        assertTrue(resume(portal))
        assertFalse(resume(portal))
        assertTrue(portal.calls.any{it.first=="POST"})
        assertOriginalPhoto()
    }

    @Test fun offlineImportedReceiptDeletionCannotBeReimportedOrDiscarded(){
        val portal=Portal()
        runBlocking{TeamReceiptCorrection.changeFromWerkbon(ctx,before,null)}
        assertTrue(rows().isEmpty())
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.requireImportAllowed(ctx,original.id)}
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.discardQueued(ctx)}
        assertTrue(resume(portal))
        assertEquals("completed",portal.state)
        assertTrue(rows().isEmpty())
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.requireImportAllowed(ctx,original.id)}
        assertOriginalPhoto()
    }

    @Test fun lostPrepareAndCompleteResponsesMoveReceiptOnceAndKeepSourcePhoto(){
        val portal=Portal()
        TeamReceiptCorrection.stage(ctx,url,before,replacement)
        portal.losePrepare=true
        assertThrows(IOException::class.java){resume(portal)}
        assertEquals("prepared",portal.state)
        assertEquals(listOf(original),rows())
        assertTrue(TeamReceiptCorrection.pending(ctx))
        // Recovery rereads the persisted journal for every invocation.
        portal.loseComplete=true
        assertThrows(IOException::class.java){resume(portal)}
        assertEquals("completed",portal.state)
        assertTrue(ExpenseStore.load(ctx).getValue(before.key).isEmpty())
        assertEquals(listOf(moved),ExpenseStore.load(ctx).getValue(afterKey))
        assertTrue(TeamReceiptCorrection.pending(ctx))
        assertFalse(TeamReceiptCorrection.canAbandon(ctx))
        assertTrue(resume(portal))
        assertFalse(TeamReceiptCorrection.pending(ctx))
        assertFalse(resume(portal))
        assertEquals(listOf(moved),rows())
        assertOriginalPhoto()
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.requireImportAllowed(ctx,original.id)}
    }

    @Test fun lostCancellationReplyNeverResurrectsDeletedReceipt(){
        val portal=Portal()
        TeamReceiptCorrection.stage(ctx,url,before,null)
        portal.loseComplete=true
        assertThrows(IOException::class.java){resume(portal)}
        assertTrue(rows().isEmpty())
        assertTrue(TeamReceiptCorrection.pending(ctx))
        assertTrue(resume(portal))
        assertFalse(TeamReceiptCorrection.pending(ctx))
        assertTrue(rows().isEmpty())
        assertOriginalPhoto()
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.requireImportAllowed(ctx,original.id)}
    }

    @Test fun lostAbandonReplyReplaysOnlyAbandonAndPreservesOriginal(){
        val portal=Portal()
        TeamReceiptCorrection.stage(ctx,url,before,replacement)
        portal.losePrepare=true
        assertThrows(IOException::class.java){resume(portal)}
        TeamReceiptCorrection.stageAbandon(ctx)
        portal.loseAbandon=true
        assertThrows(IOException::class.java){resume(portal)}
        assertEquals("abandoned",portal.state)
        assertTrue(TeamReceiptCorrection.pending(ctx))
        val prepares=portal.prepares
        assertTrue(resume(portal))
        assertEquals(prepares,portal.prepares)
        assertEquals(0,portal.completes)
        assertEquals(2,portal.abandons)
        assertFalse(TeamReceiptCorrection.pending(ctx))
        assertEquals(listOf(original),rows())
        assertOriginalPhoto()
    }

    @Test fun blockedPreflightNeverSendsPrepareAndLocalDraftCanBeDiscarded(){
        val portal=Portal().apply{blockReason="Synthetic linked document"}
        TeamReceiptCorrection.stage(ctx,url,before,replacement)
        assertThrows(IllegalStateException::class.java){resume(portal)}
        assertEquals(0,portal.prepares)
        assertTrue(TeamReceiptCorrection.canDiscardQueued(ctx))
        TeamReceiptCorrection.discardQueued(ctx)
        assertEquals(listOf(original),rows())
        assertFalse(TeamReceiptCorrection.pending(ctx))
    }

    @Test fun mismatchedCompletionPhotoLeavesJournalAndCanBeVerifiedOnRetry(){
        val portal=Portal().apply{badCompletePhoto=true}
        TeamReceiptCorrection.stage(ctx,url,before,replacement)
        assertThrows(IllegalStateException::class.java){resume(portal)}
        assertEquals(listOf(moved),rows())
        assertTrue(TeamReceiptCorrection.pending(ctx))
        portal.badCompletePhoto=false
        assertTrue(resume(portal))
        assertFalse(TeamReceiptCorrection.pending(ctx))
        assertOriginalPhoto()
    }

    @Test fun restoredAlreadyAppliedSnapshotUsesOnlyReadRequestsAndKeepsOverallPause(){
        val portal=Portal()
        TeamReceiptCorrection.stage(ctx,url,before,replacement)
        portal.loseComplete=true
        assertThrows(IOException::class.java){resume(portal)}
        val archive=snapshot("applied-pending.zip")
        assertTrue(resume(portal))
        BackupManager.restoreData(ctx,archive)
        assertTrue(TeamRestoreGate.paused(ctx))
        assertTrue(TeamReceiptCorrection.pending(ctx))
        portal.calls.clear()
        assertThrows(IllegalStateException::class.java){resume(portal)}
        assertTrue(portal.calls.isEmpty())
        assertTrue(verify(portal))
        assertTrue(portal.calls.isNotEmpty())
        assertTrue(portal.calls.all{it.first=="GET"})
        assertFalse(TeamReceiptCorrection.pending(ctx))
        assertTrue(TeamRestoreGate.paused(ctx))
        assertFalse(TeamCorrectionSync.tryBeginTransfer(ctx))
        assertEquals(listOf(moved),rows())
        assertOriginalPhoto()
    }

    @Test fun restoredOlderSnapshotNeverAppliesNewerTerminalResultSilently(){
        val portal=Portal()
        TeamReceiptCorrection.stage(ctx,url,before,replacement)
        portal.losePrepare=true
        assertThrows(IOException::class.java){resume(portal)}
        val archive=snapshot("before-pending.zip")
        assertTrue(resume(portal))
        BackupManager.restoreData(ctx,archive)
        portal.calls.clear()
        assertTrue(TeamRestoreGate.paused(ctx))
        assertThrows(IllegalStateException::class.java){verify(portal)}
        assertTrue(portal.calls.all{it.first=="GET"})
        assertTrue(TeamReceiptCorrection.pending(ctx))
        assertEquals(listOf(original),rows())
        assertOriginalPhoto()
    }
}
