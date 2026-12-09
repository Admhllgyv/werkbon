package com.admtechnics.werkbon

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val observationStamp=Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z""")
private val observationCode=Regex("[A-Z][0-9]{6}")

private fun observationInstant(value:Any?):Instant{
    require(value is String&&observationStamp.matches(value)){"Timewax gözlem tarihi geçersiz."}
    return requireNotNull(runCatching{Instant.parse(value)}.getOrNull()){"Timewax gözlem tarihi geçersiz."}
}
internal fun timewaxStampLabel(at:Instant):String =
    at.atZone(ZoneId.of("Europe/Amsterdam")).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))

internal data class TimewaxDayObservation(val status:String,val lastObservedAt:Instant?){
    val compact get()=when(status){"unknown"->"?";"stale"->"Eski";else->"Kısmi"}
    fun label(empty:Boolean):String{
        if(status=="unknown")return "Henüz doğrulanmadı"
        val prefix=if(status=="stale")"Eski okuma" else "Kısmi okuma"
        return if(empty)"$prefix · Bu okumada plan görülmedi" else prefix
    }
}
internal data class TimewaxObservationMeta(val lastSeenAt:Instant,val notSeenInLatest:Boolean,val stale:Boolean){
    val warning get()=listOfNotNull(
        if(notSeenInLatest)"Son okumada görülmedi · önceki kayıt" else null,
        if(stale)"Eski plan kaydı" else null).joinToString(" · ")
    val seenLabel get()="Son görülme: "+timewaxStampLabel(lastSeenAt)
}
internal data class TimewaxObservationView(
    val days:Map<LocalDate,TimewaxDayObservation>,
    val bookings:List<TimewaxBooking>,val fetchedAt:Instant?
){
    companion object{
        fun parse(json:JSONObject,first:LocalDate,last:LocalDate):TimewaxObservationView{
            val span=ChronoUnit.DAYS.between(first,last)
            require(span in 0L..34L&&json.opt("source")=="Timewax"&&json.opt("mode")=="browser-observation"&&
                json.opt("complete")==false&&json.opt("start")==first.toString()&&json.opt("end")==last.toString()){
                "Kısmi Timewax planı doğrulanamadı."
            }
            val days=json.getJSONArray("days")
            require(days.length()==span.toInt()+1)
            val coverage=linkedMapOf<LocalDate,TimewaxDayObservation>()
            for(i in 0 until days.length()){
                val row=days.getJSONObject(i);val date=first.plusDays(i.toLong())
                require(row.keys().asSequence().toSet()==setOf("date","lastObservedAt","status")&&row.opt("date")==date.toString())
                val status=row.opt("status")
                require(status is String&&status in setOf("unknown","partial","stale"))
                val at=if(row.isNull("lastObservedAt"))null else observationInstant(row.opt("lastObservedAt"))
                require((status=="unknown")== (at==null))
                coverage[date]=TimewaxDayObservation(status,at)
            }
            require(json.has("fetchedAt"))
            val fetched=if(json.isNull("fetchedAt"))null else observationInstant(json.opt("fetchedAt"))
            require(fetched==coverage.values.mapNotNull{it.lastObservedAt}.maxOrNull())
            val items=json.getJSONArray("events")
            // Bound display size, never truncate and present a false full plan.
            require(items.length()<=500)
            val seen=mutableSetOf<Triple<LocalDate,String?,String>>()
            val bookings=(0 until items.length()).map{i->
                val row=items.getJSONObject(i)
                require(row.keys().asSequence().toSet()==setOf("date","code","title","lastSeenAt","notSeenInLatest","stale"))
                val date=requireNotNull(runCatching{LocalDate.parse(row.getString("date"))}.getOrNull())
                require(row.opt("date")==date.toString())
                val day=requireNotNull(coverage[date])
                val observed=requireNotNull(day.lastObservedAt)
                val code=if(row.isNull("code"))null else row.opt("code") as? String?:throw IllegalArgumentException("Timewax proje kodu geçersiz.")
                val title=row.opt("title")
                require((code==null||observationCode.matches(code))&&title is String&&title.isNotBlank()&&title==title.trim()&&
                    title.length<=160&&title.none{it.code<32||it.code==127})
                val seenAt=observationInstant(row.opt("lastSeenAt"))
                val missing=row.opt("notSeenInLatest");val stale=row.opt("stale")
                require(missing is Boolean&&stale is Boolean&&seenAt<=observed&&missing==(seenAt<observed)&&
                    (day.status!="stale"||stale))
                require(seen.add(Triple(date,code,if(code==null)title else "")))
                TimewaxBooking((code?:"Kodsuz plan")+" · "+title,date,date,date,null,null,true,true,
                    TimewaxObservationMeta(seenAt,missing,stale))
            }
            return TimewaxObservationView(coverage,bookings,fetched)
        }
    }
}

/** Server capability is account-scoped and explicit. Never fall back to the
 * reviewed/Google route when an advertised observation request fails. */
internal fun timewaxPlanningPath(account:TimewaxAccount,first:LocalDate,last:LocalDate):String{
    require(account.available&&account.id.matches(Regex("[a-f0-9]{32}"))&&ChronoUnit.DAYS.between(first,last) in 0L..34L)
    val route=if(account.observationAvailable)"/api/admin/timewax-observation" else "/api/admin/timewax"
    return "$route?workerId="+TeamApi.id(account.id)+"&start=$first&end=$last"
}
