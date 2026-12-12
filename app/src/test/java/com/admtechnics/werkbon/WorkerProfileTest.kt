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
        assertEquals(WorkerPay.ownerDaily(worker,d),WorkerPay.ownerDaily(inactive,d),.001)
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
    @Test fun localRetirementPersistsWithHistoryAndNeverTargetsWrongLogin(){
        val ctx=androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val person=Worker("Synthetic worker",30.0)
        val url="https://team.example.test"
        val retired=TeamStaffRoster.retire(person,url)
        val row=org.json.JSONObject().put("id","account-a").put("role","employee").put("active",true).put("apkSourceWorker",person.name)
        Store.save(ctx,Store.defaults().copy(workers=listOf(retired)))
        val saved=Store.load(ctx).workers.single()
        assertEquals(retired,saved)
        assertFalse(saved.profile.active)
        assertEquals(person.rate,saved.rate,0.0)
        assertEquals(person.payTerms,saved.payTerms)
        assertTrue(TeamStaffRoster.current(listOf(saved)).isEmpty())
        assertEquals(row,TeamStaffRoster.retirementTarget(saved,url,listOf(row),"account-a","account-a"))
        assertNull(TeamStaffRoster.retirementTarget(saved,"https://other.example.test",listOf(row),"account-a","account-a"))
        assertNull(TeamStaffRoster.retirementTarget(saved,url,listOf(row),"different","different"))
        val admin=org.json.JSONObject(row.toString()).put("role","admin")
        assertNull(TeamStaffRoster.retirementTarget(saved,url,listOf(admin),"account-a","account-a"))
        val unbound=TeamStaffRoster.retire(person,null)
        assertNull(TeamStaffRoster.retirementTarget(unbound,url,listOf(row),"",""))
        assertEquals(row,TeamStaffRoster.retirementTarget(unbound,url,listOf(row),"account-a","account-a"))
        assertEquals(listOf(saved),TeamStaffRoster.pendingRetirements(listOf(saved),url,listOf(row),
            mapOf(person.name to "account-a"),mapOf(person.name to "account-a")))
        val disabled=org.json.JSONObject(row.toString()).put("active",false)
        assertTrue(TeamStaffRoster.pendingRetirements(listOf(saved),url,listOf(disabled),
            mapOf(person.name to "account-a"),mapOf(person.name to "account-a")).isEmpty())
    }
    @Test fun archivedWorkerRestoresExactIdentityAndCancelsRetirement(){
        val person=Worker("Synthetic employee",25.0)
        val retired=TeamStaffRoster.retire(person,"https://team.example.test")
        val restored=TeamStaffRoster.reactivate(retired)
        assertEquals(person,restored)
        assertNull(restored.profile.portalRetirement)
    }
    @Test fun recoveryRequiresExactLoginAndNeverRebindsAnotherWorkerOrAdmin(){
        val person=Worker("Synthetic employee",25.0)
        val row=org.json.JSONObject().put("id","account-a").put("username","employee").put("role","employee").put("active",false)
        assertEquals(row,WorkerAccountResolution.validateRecovery(person,"account-a","Employee",emptyMap(),emptyMap(),listOf(row)))
        val linked=org.json.JSONObject(row.toString()).put("apkSourceWorker","Other archived employee")
        assertThrows(IllegalArgumentException::class.java){WorkerAccountResolution.validateRecovery(person,"account-a","employee",emptyMap(),emptyMap(),listOf(linked))}
        assertThrows(IllegalArgumentException::class.java){WorkerAccountResolution.validateRecovery(person,"account-a","employee",mapOf("Other" to "account-a"),emptyMap(),listOf(row))}
        val admin=org.json.JSONObject(row.toString()).put("role","admin")
        assertNull(TeamStaffRoster.retirementTarget(TeamStaffRoster.retire(person,"https://team.example.test"),"https://team.example.test",listOf(admin),"account-a","account-a"))
        assertThrows(IllegalStateException::class.java){WorkerAccountResolution.validateRecovery(person,"account-a","employee",emptyMap(),emptyMap(),listOf(admin))}
    }
    @Test fun unusedLocalWorkerCanBeRemovedButHistoricalOrLinkedIdentityCannot(){
        val ctx=androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val person=Worker("Synthetic unused",30.0)
        WeekStore.save(ctx,emptyMap())
        val retired=TeamStaffRoster.retire(person,null)
        assertTrue(TeamStaffRoster.canRemoveUnused(ctx,retired))
        assertFalse(TeamStaffRoster.canRemoveUnused(ctx,TeamStaffRoster.retire(person,"https://team.example.test")))
        val historical=retired.copy(payTerms=listOf(WorkerPayTerm("2026-12-01",WorkerPayKind.OWNER,salaryEnabled=true,salary=100.0)))
        assertFalse(TeamStaffRoster.canRemoveUnused(ctx,historical))
        TeamWorkerLinks.confirm(ctx,"https://team.example.test",mapOf(person.name to "account-a"))
        assertFalse(TeamStaffRoster.canRemoveUnused(ctx,retired))
    }
    @Test fun rosterOnlyIncludesLocalActiveExactEmployeeAccounts(){
        val person=Worker("Synthetic worker",30.0)
        val real=org.json.JSONObject().put("id","account-a").put("role","employee").put("active",true).put("apkSourceWorker",person.name)
        val extra=org.json.JSONObject().put("id","test-account").put("role","employee").put("active",true).put("name",person.name)
        val admin=org.json.JSONObject().put("id","admin").put("role","admin").put("active",true)
        val users=listOf(real,extra,admin)
        assertEquals(real,TeamStaffRoster.currentAccount(person,users))
        assertNull(TeamStaffRoster.currentAccount(person,listOf(extra)))
        assertNull(TeamStaffRoster.currentAccount(TeamStaffRoster.retire(person,null),users))
        assertNull(TeamStaffRoster.currentAccount(person,users,"wrong","wrong"))
        assertEquals(listOf(real,extra),TeamStaffRoster.employeeAccounts(users))
    }
    @Test fun linkedAdministratorCanAppearAsStaffWithoutBecomingRetirementTarget(){
        val person=Worker("Synthetic owner",30.0)
        val admin=org.json.JSONObject().put("id","account-a").put("role","admin").put("active",true)
            .put("name",person.name)
        assertNull(TeamStaffRoster.currentAccount(person,listOf(admin)))
        val linked=org.json.JSONObject(admin.toString()).put("apkSourceWorker",person.name)
        assertEquals(linked,TeamStaffRoster.currentAccount(person,listOf(linked),"account-a","account-a"))
        assertNull(TeamStaffRoster.currentAccount(person,listOf(linked),"other-account","account-a"))
        val retired=TeamStaffRoster.retire(person,"https://team.example.test")
        assertNull(TeamStaffRoster.currentAccount(retired,listOf(linked),"account-a","account-a"))
        assertNull(TeamStaffRoster.retirementTarget(retired,"https://team.example.test",listOf(linked),"account-a","account-a"))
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
