package com.admtechnics.werkbon

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import org.json.JSONObject

/** Exact date/time multisets, not just totals or transport IDs. */
internal object TeamSignatureCoverage {
    data class Coverage(val signedMinutes: Int, val totalMinutes: Int)
    private data class WorkKey(val worker: String, val row: PdfMaker.SignedWorkRow)
    fun parseTime(value: String): Int {
        require(Regex("[0-9]{2}:[0-9]{2}").matches(value)) { "İmza saati geçersiz." }
        val time=LocalTime.parse(value)
        return time.hour*60+time.minute
    }
    fun validatePeriod(start: LocalDate,end: LocalDate) {
        require(ChronoUnit.DAYS.between(start,end) in 0L..30L) { "İmza dönemi geçersiz." }
    }
    fun parseRows(signature: JSONObject,start: LocalDate,end: LocalDate): List<PdfMaker.SignedWorkRow> {
        validatePeriod(start,end)
        val rows=signature.getJSONArray("workRows")
        require(rows.length() in 1..500) { "İmzalanan saat sayısı geçersiz." }
        return (0 until rows.length()).map { i ->
            val r=rows.getJSONObject(i)
            val date=LocalDate.parse(r.getString("workDate"))
            require(date>=start&&date<=end) { "İmzalanan gün dönem dışında." }
            PdfMaker.SignedWorkRow(date,parseTime(r.getString("start")),parseTime(r.getString("end")),r.getInt("breakMinutes"))
        }.sortedWith(compareBy({it.date},{it.start},{it.end},{it.pause}))
    }
    fun localRows(weeks: Map<String,List<WorkEntry>>, label: String, worker: String,
                  start: LocalDate,end: LocalDate): List<PdfMaker.SignedWorkRow> {
        validatePeriod(start,end)
        return (0L..ChronoUnit.DAYS.between(start,end)).flatMap { offset ->
            val date=start.plusDays(offset)
            weeks[TeamImport.weekKey(date)].orEmpty().filter {
                it.project==label&&it.worker==worker&&it.day==date.dayOfWeek.value-1
            }.map { PdfMaker.SignedWorkRow(date,it.start,it.end,it.pause) }
        }.sortedWith(compareBy({it.date},{it.start},{it.end},{it.pause}))
    }
    fun verifyRange(weeks: Map<String,List<WorkEntry>>,label:String,worker:String,start:LocalDate,end:LocalDate,
                    signed:List<PdfMaker.SignedWorkRow>):Boolean {
        val local=localRows(weeks,label,worker,start,end)
        return local.isNotEmpty()&&local.groupingBy { it }.eachCount()==signed.groupingBy { it }.eachCount()
    }
    /** For overlapping signatures take the maximum proven multiplicity, never the sum. */
    fun coverage(entries: List<WorkEntry>,monday:LocalDate,signatures:List<PdfMaker.PdfSignature>): Coverage {
        val covered=mutableMapOf<WorkKey,Int>()
        val sunday=monday.plusDays(6)
        for(s in signatures) {
            val counts=s.workRows.filter { it.date>=monday&&it.date<=sunday }
                .map { WorkKey(s.worker,it) }.groupingBy { it }.eachCount()
            for((key,n) in counts) covered[key]=maxOf(covered[key]?:0,n)
        }
        var signed=0;var total=0
        for(e in entries) {
            val row=PdfMaker.SignedWorkRow(monday.plusDays(e.day.toLong()),e.start,e.end,e.pause)
            total+=row.minutes
            val key=WorkKey(e.worker,row);val n=covered[key]?:0
            if(n>0){signed+=row.minutes;covered[key]=n-1}
        }
        return Coverage(signed,total)
    }
}
