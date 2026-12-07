package com.admtechnics.werkbon

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class TeamSignatureCoverageTest {
    private val label="TEST - Site"
    private val worker="Synthetic worker"
    private val mon=LocalDate.parse("2026-12-28")
    private fun entry(day:Int,end:Int=945)=WorkEntry(day,label,worker,420,45,end)
    private fun row(date:LocalDate,end:Int=945)=PdfMaker.SignedWorkRow(date,420,end,45)
    private fun signature(id:String,rows:List<PdfMaker.SignedWorkRow>,name:String=worker)=PdfMaker.PdfSignature(
        id,name,name,label,"Synthetic signer","2026-12-31T12:00:00Z",rows.minOf { it.date },rows.maxOf { it.date },rows,byteArrayOf(1),false)

    @Test fun exactPeriodDoesNotRequireOtherDaysButRejectsChangedOrAdditionalRows() {
        val weeks=mapOf("2026-W53" to listOf(entry(0),entry(1),entry(2),entry(3),entry(4)))
        val signed=(0L..2L).map { row(mon.plusDays(it)) }
        assertTrue(TeamSignatureCoverage.verifyRange(weeks,label,worker,mon,mon.plusDays(2),signed))
        assertFalse(TeamSignatureCoverage.verifyRange(weeks,label,worker,mon,mon.plusDays(3),signed))
        val changed=mapOf("2026-W53" to listOf(entry(0,930),entry(1),entry(2),entry(3),entry(4)))
        assertFalse(TeamSignatureCoverage.verifyRange(changed,label,worker,mon,mon.plusDays(2),signed))
        assertFalse(TeamSignatureCoverage.verifyRange(weeks,label,worker,mon,mon.plusDays(2),signed+signed.first()))
        assertFalse(TeamSignatureCoverage.verifyRange(weeks,label,"Other worker",mon,mon.plusDays(2),signed))
    }

    @Test fun crossWeekAndYearVerifiesOriginalFullPeriod() {
        val start=mon.plusDays(4);val end=mon.plusDays(7)
        val weeks=mapOf("2026-W53" to listOf(entry(4)),"2027-W1" to listOf(entry(0)))
        val signed=listOf(row(start),row(end))
        assertTrue(TeamSignatureCoverage.verifyRange(weeks,label,worker,start,end,signed))
        assertFalse(TeamSignatureCoverage.verifyRange(mapOf("2026-W53" to listOf(entry(4))),label,worker,start,end,signed))
        val coverage=TeamSignatureCoverage.coverage(listOf(entry(4)),mon,listOf(signature("cross",signed)))
        assertEquals(480,coverage.signedMinutes);assertEquals(480,coverage.totalMinutes)
    }

    @Test fun overlappingSignaturesDoNotDoubleCountAndPartialCoverageIsExact() {
        val days=(0..4).map { entry(it,if(it==4)885 else 945) }
        val a=signature("a",(0L..2L).map { row(mon.plusDays(it)) })
        val b=signature("b",listOf(row(mon.plusDays(2)),row(mon.plusDays(3)),row(mon.plusDays(4),885)))
        val partial=TeamSignatureCoverage.coverage(days,mon,listOf(a,a))
        assertEquals(1440,partial.signedMinutes);assertEquals(2340,partial.totalMinutes)
        val full=TeamSignatureCoverage.coverage(days,mon,listOf(a,b))
        assertEquals(2340,full.signedMinutes);assertEquals(2340,full.totalMinutes)
        assertEquals(0,TeamSignatureCoverage.coverage(days,mon,listOf(signature("other",a.workRows,"Other worker"))).signedMinutes)
    }
}
