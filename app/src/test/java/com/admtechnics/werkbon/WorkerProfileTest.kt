package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class WorkerProfileTest{
    @Test fun activeAndSalaryIndependentAndOldRatePreserved(){
        val d=LocalDate.of(2026,12,7)
        val worker=Worker("Synthetic owner",0.0,listOf(WorkerPayTerm("2026-12-01",WorkerPayKind.OWNER,salaryEnabled=true,salary=1000.0)))
        val inactive=worker.copy(profile=WorkerProfile(active=false))
        assertTrue(worker.isField(d));assertFalse(inactive.isField(d))
        assertEquals(WorkerPay.fixed(worker,d,d.plusDays(6),false),WorkerPay.fixed(inactive,d,d.plusDays(6),false),.001)
        val office=worker.copy(payTerms=listOf(WorkerPayTerm("2026-12-01",WorkerPayKind.OFFICE)))
        assertFalse(office.isField(d))
        assertTrue(office.copy(profile=WorkerProfile(fieldOverride=true)).isField(d))
    }
    @Test fun personalDefaultsRoundTripAndLegacyFallback(){
        val p=WorkerProfile(email="office@example.test",start=420,pause=45,end=945)
        assertEquals(p,WorkerProfile.parse(p.json()))
        assertEquals(listOf(420,45,945),Worker("Synthetic",30.0,profile=p).workDefaults())
        assertEquals(WorkerProfile(),WorkerProfile.parse(null))
        assertThrows(IllegalArgumentException::class.java){WorkerProfile(start=420,pause=45,end=440)}
    }
    @Test fun sameDateCorrectionAndScheduledCancellationSurviveStoreRoundTrip(){
        val ctx=androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val today=LocalDate.of(2026,12,8)
        val old=WorkerPayTerm("2026-12-08",WorkerPayKind.OWNER,salaryEnabled=true)
        val plan=old.copy(start="2026-12-09",salary=1800.0,extra=200.0,meal=220.0)
        val worker=Worker("Synthetic owner",0.0,listOf(old,plan))
        val fixed=WorkerPay.correct(worker,old,plan.copy(start=old.start))
        assertEquals(2220.0,WorkerPay.at(fixed,today)!!.monthly,.001)
        assertEquals(plan,WorkerPay.at(fixed,today.plusDays(1)))
        assertEquals(old,fixed.payRevisions.single().previous)
        val corrected=WorkerPay.cancelScheduled(fixed,plan,today)
        assertEquals(1,corrected.payTerms.size)
        assertEquals(2220.0,WorkerPay.at(corrected,today.plusDays(1))!!.monthly,.001)
        assertEquals(2,corrected.payRevisions.size)
        Store.save(ctx,Store.defaults().copy(workers=listOf(corrected)))
        assertEquals(corrected,Store.load(ctx).workers.single())
        assertThrows(IllegalArgumentException::class.java){WorkerPay.cancelScheduled(fixed,old,today)}
        assertThrows(IllegalArgumentException::class.java){WorkerPay.correct(fixed,old,old.copy(salary=5.0))}
    }
    @Test fun serverManagementBindingDoesNotTrustDraftOrDisplayName(){
        val person=Worker("Synthetic",30.0)
        val unbound=org.json.JSONObject().put("id","a").put("name",person.name).put("role","employee").put("active",true)
        assertNull(WorkerAccountResolution.bound(person.name,"","a",listOf(unbound)))
        WorkerAccountResolution.validateChoice(person,"a",emptyMap(),mapOf(person.name to "a"),listOf(unbound))
        val bound=org.json.JSONObject(unbound.toString()).put("apkSourceWorker",person.name)
        assertEquals(bound,WorkerAccountResolution.bound(person.name,"","a",listOf(bound)))
        assertNull(WorkerAccountResolution.bound(person.name,"b","a",listOf(bound)))
        assertNull(WorkerAccountResolution.bound(person.name,"","b",listOf(bound)))
        assertThrows(IllegalArgumentException::class.java){WorkerAccountResolution.validateChoice(person,"a",emptyMap(),mapOf(person.name to "a","Other" to "a"),listOf(unbound))}
    }
}
