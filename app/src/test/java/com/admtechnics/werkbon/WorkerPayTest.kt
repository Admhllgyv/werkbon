package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class WorkerPayTest{
    private val first=LocalDate.of(2026,12,7)
    private val last=first.plusDays(6)
    @Test fun fixedWeeklyAndMonthlyAmountsAreNotRoundedPerDay(){
        val a=Worker("Owner",0.0,listOf(WorkerPayTerm("2026-12-01",WorkerPayKind.OWNER,salaryEnabled=true,salary=1800.0,extra=200.0,meal=220.0)))
        val b=Worker("Office",0.0,listOf(WorkerPayTerm("2026-12-01",WorkerPayKind.OFFICE,salaryEnabled=false,salary=1200.0,extra=200.0,meal=220.0)))
        assertEquals(512.31,r2(WorkerPay.fixed(a,first,last,false)),.001)
        assertEquals(0.0,WorkerPay.fixed(b,first,last,false),.001)
        assertEquals(2220.0,WorkerPay.fixed(a,LocalDate.of(2026,12,1),LocalDate.of(2026,12,31),true),.001)
        val on=WorkerPay.append(b,WorkerPayTerm("2026-12-07",WorkerPayKind.OFFICE,salaryEnabled=true,salary=1200.0,extra=200.0,meal=220.0))
        assertEquals(886.15,r2(WorkerPay.fixed(a,first,last,false)+WorkerPay.fixed(on,first,last,false)),.001)
        val off=WorkerPay.append(a,WorkerPayTerm("2026-12-10",WorkerPayKind.OWNER))
        assertEquals(2220.0*12/52*3/7,WorkerPay.fixed(off,first,last,false),.001)
        assertEquals(0.0,WorkerPay.fixed(off,first.plusWeeks(1),last.plusWeeks(1),false),.001)
    }
    @Test fun rateChangesNeverRewriteLegacyOrFutureTerms(){
        val w=Worker("Synthetic",40.0)
        val future=WorkerPay.append(w,WorkerPayTerm("2027-01-01",WorkerPayKind.SUBCONTRACTOR,42.0))
        val earlier=WorkerPay.append(future,WorkerPayTerm("2026-12-09",WorkerPayKind.SUBCONTRACTOR,41.0))
        assertEquals(40.0,WorkerPay.hourly(earlier,first)!!,.001)
        assertEquals(41.0,WorkerPay.hourly(earlier,first.plusDays(3))!!,.001)
        assertEquals(42.0,WorkerPay.hourly(earlier,LocalDate.of(2027,1,1))!!,.001)
        assertThrows(IllegalArgumentException::class.java){WorkerPay.append(earlier,WorkerPayTerm("2026-12-09",WorkerPayKind.SUBCONTRACTOR,50.0))}
    }
}
