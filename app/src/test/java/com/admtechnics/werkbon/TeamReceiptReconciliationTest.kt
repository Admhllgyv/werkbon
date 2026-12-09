package com.admtechnics.werkbon

import android.content.Context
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
        Store.save(ctx,Store.defaults().copy(projects=listOf(project),categories=listOf("Parking")))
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
