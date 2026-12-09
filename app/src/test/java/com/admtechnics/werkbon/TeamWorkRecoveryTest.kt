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
import java.io.IOException
import java.time.LocalDate

/** Reproduces the old portal's exact missing-route response against the
 * production durable correction path, then reconnects to a synthetic server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TeamWorkRecoveryTest {
    private val ctx get()=ApplicationProvider.getApplicationContext<Context>()
    private val project=Project("E123456","Synthetic site","Synthetic customer")
    private val worker=Worker("Synthetic worker",20.0)
    private val id="a".repeat(32);private val workerId="b".repeat(32)
    private val projectId="c".repeat(32);private val operationId="d".repeat(32)
    private val session=TeamConnection("https://portal.example.test","synthetic","Synthetic")
    private val date=LocalDate.of(2026,12,8)
    private val old=WorkEntry(1,TeamProjectKeys.label(project),worker.name,420,45,1065,"team:$id")
    private val before=TeamCorrectionSync.Located(date,old)
    private val changed=old.copy(pause=105)
    @Before fun seed(){
        ctx.filesDir.listFiles().orEmpty().forEach{it.deleteRecursively()}
        ctx.getSharedPreferences(TeamRestoreGate.PREFS,Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("team_apk_worker_links",Context.MODE_PRIVATE).edit().clear().commit()
        Store.save(ctx,Store.defaults().copy(customers=listOf(Customer(project.customerName,btw="BE0000000000")),
            workers=listOf(worker),projects=listOf(project),sentInvoices=emptyList()))
        TeamWorkerLinks.confirm(ctx,session.url,mapOf(worker.name to workerId))
        WeekStore.save(ctx,mapOf(before.key to listOf(old)))
    }
    private inner class Portal:TeamCorrectionSync.Transport{
        override val session=this@TeamWorkRecoveryTest.session
        var readFailure:Exception?=TeamApi.HttpFailure(404,"Sayfa bulunamadı.","Sayfa bulunamadı.")
        var postFailure:Exception?=null
        var losePrepare=false
        var loseComplete=false
        var state="none"
        var prepares=0;var completes=0
        var sourceWorker=worker.name
        var projectLinked=true
        var usersRead=0
        private var request:JSONObject?=null
        val original=JSONObject().put("id",id).put("workerId",workerId).put("projectId",projectId)
            .put("workDate",date.toString()).put("start","07:00").put("end","17:45").put("breakMinutes",45)
            .put("note","").put("revision",2)
        override fun requireCurrent(){}
        private fun op()=JSONObject().put("id",operationId).put("state",state).put("original",original)
            .put("change",requireNotNull(request))
        private fun copy(x:JSONObject)=JSONObject(x.toString())
        override suspend fun json(path:String,method:String,body:JSONObject?):JSONObject{
            val root="/api/admin/entries/$id"
            return when(method to path){
                "GET" to "$root/werkbon"->{
                    readFailure?.let{throw it}
                    copy(JSONObject().put("entry",JSONObject(original.toString()).put("status","imported")))
                }
                "GET" to "/api/admin/apk-project-links"->JSONObject().put("links",JSONArray().apply{
                    if(projectLinked)put(JSONObject().put("sourceKey",TeamProjectKeys.legacy(project)).put("projectId",projectId)
                        .put("code",project.code).put("name",project.name).put("customerName",project.customerName))
                })
                "GET" to "/api/admin/users"->{
                    usersRead++
                    JSONObject().put("users",JSONArray().put(JSONObject().put("id",workerId).put("apkSourceWorker",sourceWorker)))
                }
                "POST" to "$root/prepare-correction"->{
                    prepares++
                    postFailure?.let{throw it}
                    if(request==null){request=copy(requireNotNull(body));state="prepared"}else check(request.toString()==body.toString())
                    if(losePrepare){losePrepare=false;throw IOException("Lost prepare reply")}
                    copy(JSONObject().put("correction",op()))
                }
                "GET" to "/api/admin/work-corrections/$operationId"->copy(JSONObject().put("correction",op()))
                "POST" to "/api/admin/work-corrections/$operationId/complete"->{
                    completes++;check(body?.getInt("revision")==2);state="completed"
                    if(loseComplete){loseComplete=false;throw IOException("Lost complete reply")}
                    copy(JSONObject().put("correction",op()))
                }
                else->error("Unexpected request: $method $path")
            }
        }
    }
    private fun rows()=WeekStore.load(ctx).values.flatten()
    private fun edit(portal:Portal,replacement:WorkEntry?=changed)=runBlocking{TeamCorrectionSync.changeUsing(ctx,portal,before,replacement)}
    private fun resume(portal:Portal)=runBlocking{TeamCorrectionSync.resumeUsing(ctx,portal)}
    @Test fun missingRouteSavesExactlyOnceAndReconnectCompletesTheOriginalRevision(){
        val portal=Portal()
        edit(portal)
        assertEquals(listOf(changed),rows())
        assertTrue(TeamCorrectionSync.pendingLocalSaved(ctx))
        assertTrue(TeamCorrectionSync.pendingMessage(ctx).contains("Portalın saat düzeltme adresi bulunamadı"))
        assertEquals(0,portal.prepares)
        TeamCorrectionSync.validate(ctx)
        assertFalse(resume(portal))
        assertEquals(listOf(changed),rows())
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.requireFinancialStable(ctx)}
        assertFalse(TeamCorrectionSync.tryBeginTransfer(ctx))
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.requireWerkbonReadable(ctx,before.key,old.project)}
        portal.readFailure=null
        assertTrue(resume(portal))
        assertEquals(1,portal.prepares);assertEquals(1,portal.completes)
        assertEquals(listOf(changed),rows());assertFalse(TeamCorrectionSync.pending(ctx))
    }
    @Test fun offlineCancellationCanBeSafelyUndoneAndReservesOriginalInterval(){
        val portal=Portal().apply{readFailure=IOException("Offline")}
        edit(portal,null)
        assertTrue(rows().isEmpty())
        assertTrue(TeamCorrectionSync.canDiscardQueued(ctx))
        assertThrows(IllegalStateException::class.java){
            TeamCorrectionSync.requireManualWorkAllowed(ctx,before.copy(row=old.copy(sourceId="")))
        }
        TeamCorrectionSync.discardQueued(ctx)
        assertEquals(listOf(old),rows());assertFalse(TeamCorrectionSync.pending(ctx))
        assertEquals(0,portal.prepares)
    }
    @Test fun recordNotFoundAndAuthorizationErrorsNeverBecomeLocalSuccess(){
        val portal=Portal()
        for((status,detail) in listOf(404 to "Werkbon kaydı bulunamadı veya durumu değişti.",401 to "Login",403 to "Forbidden",409 to "Conflict")){
            portal.readFailure=TeamApi.HttpFailure(status,detail,detail)
            assertThrows(TeamApi.HttpFailure::class.java){edit(portal)}
            assertEquals(listOf(old),rows());assertFalse(TeamCorrectionSync.pendingLocalSaved(ctx))
            TeamCorrectionSync.discardQueued(ctx)
        }
        assertEquals(0,portal.prepares)
    }
    @Test fun missingPostRouteDoesNotPretendAnAmbiguousWriteWasOnlyARead(){
        val portal=Portal().apply{readFailure=null;postFailure=TeamApi.HttpFailure(404,"Sayfa bulunamadı.","Sayfa bulunamadı.")}
        assertThrows(TeamApi.HttpFailure::class.java){edit(portal)}
        assertEquals(listOf(old),rows())
        assertFalse(TeamCorrectionSync.canDiscardQueued(ctx))
        assertEquals(1,portal.prepares)
    }
    @Test fun localSaveSurvivesLostPrepareAndCompleteRepliesWithoutDuplicateWork(){
        val portal=Portal()
        edit(portal)
        portal.readFailure=null;portal.losePrepare=true
        assertThrows(IOException::class.java){resume(portal)}
        assertEquals(listOf(changed),rows())
        assertFalse(TeamCorrectionSync.canDiscardQueued(ctx))
        portal.loseComplete=true
        assertThrows(IOException::class.java){resume(portal)}
        assertTrue(TeamCorrectionSync.pendingLocalSaved(ctx))
        assertTrue(resume(portal))
        assertEquals(2,portal.prepares);assertEquals(1,portal.completes)
        assertEquals(listOf(changed),rows());assertFalse(TeamCorrectionSync.pending(ctx))
    }
    @Test fun reconnectWithDifferentOriginalRetainsLocalAndJournalWithoutPosting(){
        val portal=Portal()
        edit(portal)
        portal.readFailure=null;portal.original.put("breakMinutes",60)
        assertThrows(IllegalStateException::class.java){resume(portal)}
        assertTrue(TeamCorrectionSync.pendingLocalSaved(ctx))
        assertEquals(listOf(changed),rows());assertEquals(0,portal.prepares)
        TeamCorrectionSync.discardQueued(ctx)
        assertEquals(listOf(old),rows())
    }
    @Test fun exactServerWorkerLinkRecoversMissingLocalPreferencesAndEditsEndTime(){
        ctx.getSharedPreferences("team_apk_worker_links",Context.MODE_PRIVATE).edit().clear().commit()
        val portal=Portal().apply{readFailure=null}
        val shortened=old.copy(end=17*60+15)
        edit(portal,shortened)
        assertEquals(listOf(shortened),rows())
        assertFalse(TeamCorrectionSync.pending(ctx))
        assertEquals(1,portal.prepares);assertEquals(1,portal.completes)
        assertTrue(portal.usersRead>=2)
    }
    @Test fun unrelatedAccountDraftDoesNotBlockExactImportedCorrection(){
        val other=Worker("Other synthetic worker",20.0)
        Store.save(ctx,Store.load(ctx).copy(workers=listOf(worker,other)))
        TeamWorkerLinks.saveDraft(ctx,session.url,mapOf(other.name to "e".repeat(32)))
        val portal=Portal().apply{readFailure=null}
        edit(portal)
        assertEquals(listOf(changed),rows())
        assertFalse(TeamCorrectionSync.pending(ctx))
        assertTrue(TeamWorkerLinks.hasDraft(ctx,session.url))
        assertEquals(1,portal.prepares)
    }
    @Test fun missingWorkerOrProjectLinkSavesLocallyThenReconcilesWhenExactLinkReturns(){
        val portal=Portal().apply{readFailure=null;sourceWorker=""}
        edit(portal)
        assertEquals(listOf(changed),rows())
        assertTrue(TeamCorrectionSync.pendingLocalSaved(ctx))
        assertTrue(TeamCorrectionSync.pendingMessage(ctx).contains("çalışan bağlantısı eksik"))
        assertEquals(0,portal.prepares)
        portal.sourceWorker=worker.name;portal.projectLinked=false
        assertFalse(resume(portal))
        assertTrue(TeamCorrectionSync.pendingMessage(ctx).contains("proje bağlantısı eksik"))
        assertEquals(listOf(changed),rows());assertEquals(0,portal.prepares)
        portal.projectLinked=true
        assertTrue(resume(portal))
        assertEquals(listOf(changed),rows());assertFalse(TeamCorrectionSync.pending(ctx))
        assertEquals(1,portal.prepares);assertEquals(1,portal.completes)
    }
    @Test fun conflictingWorkerLinkOrChangedOriginalNeverPostsOrReplacesLocalRecord(){
        val portal=Portal().apply{readFailure=null}
        TeamWorkerLinks.saveDraft(ctx,session.url,mapOf(worker.name to "e".repeat(32)))
        assertThrows(IllegalStateException::class.java){edit(portal)}
        assertEquals(listOf(old),rows());assertFalse(TeamCorrectionSync.pendingLocalSaved(ctx))
        assertEquals(0,portal.prepares)
        TeamCorrectionSync.discardQueued(ctx)
        ctx.getSharedPreferences("team_apk_worker_links",Context.MODE_PRIVATE).edit().clear().commit()
        portal.sourceWorker="";portal.original.put("end","17:00")
        assertThrows(IllegalStateException::class.java){edit(portal)}
        assertEquals(listOf(old),rows());assertFalse(TeamCorrectionSync.pendingLocalSaved(ctx));assertEquals(0,portal.prepares)
    }
    @Test fun olderUnsentIntentCanBeReplacedAndInterruptedRollbackNeverPosts(){
        val portal=Portal()
        TeamCorrectionSync.stageFromWerkbon(ctx,session.url,before,before.copy(row=old.copy(pause=90)))
        edit(portal)
        assertEquals(listOf(changed),rows())
        // Simulate process death after the rollback intent was persisted.
        val raw=JSONObject(DataFiles.readText(ctx,TeamCorrectionSync.FILE)!!).put("discarding",true)
        DataFiles.writeText(ctx,TeamCorrectionSync.FILE,raw.toString())
        assertFalse(resume(portal))
        assertEquals(listOf(old),rows())
        assertFalse(TeamCorrectionSync.pending(ctx));assertEquals(0,portal.prepares)
    }
}
