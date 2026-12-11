package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class WorkerPayTest{
    private val first=LocalDate.of(2026,12,7)
    private val last=first.plusDays(6)
    @Test fun ownerCostIsDeductedOncePerWorkedDateAndOfficeIsExcluded(){
        val owner=Worker("Owner",0.0,listOf(WorkerPayTerm("2026-12-01",WorkerPayKind.OWNER,salaryEnabled=true,salary=1600.0,extra=150.0,meal=210.0)))
        val office=Worker("Office",0.0,listOf(WorkerPayTerm("2026-12-01",WorkerPayKind.OFFICE,salaryEnabled=true,salary=900.0)))
        val field=Worker("Crew",37.0)
        val state=Store.defaults().copy(workers=listOf(owner,office,field),
            customers=listOf(Customer("Synthetic",btw="",rate=51.0)),projects=listOf(Project("T1","One","Synthetic"),Project("T2","Two","Synthetic")))
        fun row(day:Int,name:String,project:String)=ReportWork(first.plusDays(day.toLong()),2026,50,
            WorkEntry(day,project,name,420,0,480))
        val work=listOf(row(0,"Crew","T1 - One"),row(0,"Owner","T2 - Two"),
            row(1,"Crew","T1 - One"),row(2,"Office","T2 - Two"))
        val week=periodFinance(state,work,first,last)
        assertEquals(153.0,week.revenue,.001)
        assertEquals(74.0,week.hourly,.001)
        assertEquals(1960.0*12/261*2,week.fixed,.001)
        assertTrue(week.lines.none{it.name=="Office"})
        assertEquals(week.left,periodFinance(state,work,first.withDayOfMonth(1),last.withDayOfMonth(31)).left,.001)
        assertEquals(0.0,periodFinance(state,emptyList(),first,last).fixed,.001)
        val disabled=WorkerPay.append(owner,WorkerPayTerm(first.plusDays(1).toString(),WorkerPayKind.OWNER))
        assertEquals(1960.0*12/261,periodFinance(state.copy(workers=listOf(disabled,office,field)),work,first,last).fixed,.001)
    }
    @Test fun archivedOwnerDoesNotBlockReplacementOrDoubleDeductHistoricalSalary(){
        val oldTerm=WorkerPayTerm("2026-12-01",WorkerPayKind.OWNER,salaryEnabled=true,salary=1800.0)
        val retired=Worker("Former owner",0.0,listOf(oldTerm),WorkerProfile(active=false))
        val date=first.plusDays(2)
        val next=Worker("Current owner",0.0,listOf(WorkerPayTerm(date.toString(),WorkerPayKind.OWNER,salaryEnabled=true,salary=2220.0)))
        val crew=Worker("Synthetic crew",20.0)
        assertFalse(WorkerPay.activeOwnerConflict(listOf(retired,crew),date))
        assertTrue(WorkerPay.activeOwnerConflict(listOf(retired.copy(profile=WorkerProfile())),date))
        val workers=WorkerPay.updateCurrentWorker(listOf(retired,crew),next,date)
        val old=workers.single{it.name==retired.name}
        val current=workers.single{it.name==next.name}
        assertEquals(oldTerm,WorkerPay.at(old,date.minusDays(1)))
        assertEquals(1800.0*12/261,WorkerPay.contributionDaily(old,date.minusDays(1),date),.001)
        assertEquals(0.0,WorkerPay.contributionDaily(old,date,date),.001)
        assertEquals(0.0,WorkerPay.contributionDaily(current,date.minusDays(1),date),.001)
        assertEquals(2220.0*12/261,WorkerPay.contributionDaily(current,date,date),.001)
        assertTrue(current.profile.ownerPayStartsHere)
        assertThrows(IllegalArgumentException::class.java){WorkerPay.updateCurrentWorker(listOf(retired.copy(profile=WorkerProfile())),next,date)}
        val state=Store.defaults().copy(workers=workers,customers=listOf(Customer("Synthetic",btw="",rate=40.0)),
            projects=listOf(Project("T1","One","Synthetic")))
        val rows=listOf(ReportWork(date.minusDays(1),2026,50,WorkEntry(1,"T1 - One",crew.name,420,0,480)),
            ReportWork(date,2026,50,WorkEntry(2,"T1 - One",crew.name,420,0,480)))
        assertEquals((1800.0+2220.0)*12/261,periodFinance(state,rows,first,last).fixed,.001)
    }
    @Test fun projectSalarySharesReconcileWithOneDailyOwnerDeduction(){
        val owner=Worker("Synthetic owner",0.0,listOf(WorkerPayTerm("2026-01-01",WorkerPayKind.OWNER,salaryEnabled=true,salary=1800.0)))
        val crew=Worker("Synthetic crew",20.0)
        val office=Worker("Synthetic office",0.0,listOf(WorkerPayTerm("2026-01-01",WorkerPayKind.OFFICE)))
        val state=Store.defaults().copy(workers=listOf(owner,crew,office))
        fun row(day:Int,name:String,project:String,minutes:Int)=ReportWork(first.plusDays(day.toLong()),2026,50,
            WorkEntry(day,project,name,420,0,420+minutes))
        val rows=listOf(row(0,owner.name,"One",120),row(0,crew.name,"Two",360),row(1,crew.name,"Two",480),row(2,office.name,"One",480))
        val daily=1800.0*12/261
        val one=projectFixedSalaryShares(state,rows,rows.filter{it.entry.project=="One"})
        val two=projectFixedSalaryShares(state,rows,rows.filter{it.entry.project=="Two"})
        assertEquals(daily/4,one.getValue(owner.name),.001)
        assertEquals(daily*1.75,two.getValue(owner.name),.001)
        assertEquals(daily*2,one.values.sum()+two.values.sum(),.001)
        assertTrue(projectFixedSalaryShares(state,rows,emptyList()).isEmpty())
    }

    @Test fun rosterAndSalaryDisplayUseTheSamePeriodCost(){
        val first=java.time.LocalDate.of(2026,12,7)
        val owner=Worker("Synthetic owner",0.0,listOf(WorkerPayTerm("2026-01-01",WorkerPayKind.OWNER,salaryEnabled=true,salary=1800.0)))
        val hourly=Worker("Synthetic field",20.0)
        val retired=Worker("Synthetic former",18.0,profile=WorkerProfile(active=false))
        val office=Worker("Synthetic office",0.0,listOf(WorkerPayTerm("2026-01-01",WorkerPayKind.OFFICE)))
        val project=Project("TEST","Synthetic site","Synthetic customer")
        val state=Store.defaults().copy(workers=listOf(owner,hourly,retired,office),projects=listOf(project),customers=listOf(Customer("Synthetic customer",btw="",rate=30.0)))
        val label=TeamProjectKeys.label(project)
        val rows=listOf(ReportWork(first,2026,50,WorkEntry(0,label,hourly.name,420,45,945)),
            ReportWork(first,2026,50,WorkEntry(0,label,owner.name,420,45,945)))
        val finance=periodFinance(state,rows,first,first.plusDays(6))
        val costs=datedWorkforceCosts(state,rows)
        assertEquals(listOf(owner.name,hourly.name,office.name),currentWorkerNames(state))
        val ownerPay=workerPayDisplay(state,owner.name,costs,finance,first.plusDays(6))
        assertEquals(WorkerPayKind.OWNER,ownerPay.role)
        assertEquals(1800.0*12/261,ownerPay.amount!!,.001)
        assertEquals(finance.fixed,ownerPay.amount!!,.001)
        assertEquals(160.0,workerPayDisplay(state,hourly.name,costs,finance,first.plusDays(6)).amount!!,.001)
        assertNull(workerPayDisplay(state,office.name,costs,finance,first.plusDays(6)).amount)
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
    @Test fun oldOwnerDatesUseFirstAppliedSalaryAndOfficeDesignationExcludesLegacyHours(){
        val before=LocalDate.of(2020,1,6)
        val applied=LocalDate.of(2020,2,1)
        val owner=Worker("Legacy manager",22.0,listOf(WorkerPayTerm(applied.toString(),WorkerPayKind.OWNER,salaryEnabled=true,salary=1700.0,extra=100.0)))
        val office=Worker("Excluded",19.0,listOf(WorkerPayTerm(applied.toString(),WorkerPayKind.OFFICE)))
        assertEquals(1800.0*12/261,WorkerPay.contributionDaily(owner,before,applied),.001)
        assertEquals(WorkerPayKind.OWNER,WorkerPay.contributionKind(owner,before,applied))
        assertEquals(WorkerPayKind.OFFICE,WorkerPay.contributionKind(office,before,applied))
        assertEquals(0.0,WorkerPay.contributionDaily(owner,before,before),.001)
        val worker=Worker("Other",20.0)
        val future=WorkerPay.append(worker,WorkerPayTerm("2030-01-01",WorkerPayKind.SUBCONTRACTOR,25.0))
        val clean=WorkerPay.discardFuture(future,applied)
        assertTrue(clean.payTerms.isEmpty())
        assertEquals(20.0,WorkerPay.hourly(clean,LocalDate.of(2030,1,1))!!,.001)
        assertEquals("CANCELLED_SCHEDULE",clean.payRevisions.single().action)
    }
}
