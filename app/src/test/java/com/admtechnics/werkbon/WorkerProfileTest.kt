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
}
