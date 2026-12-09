package com.admtechnics.werkbon

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

internal object SyntheticTimewaxObservation{
    val first=LocalDate.of(2026,12,7)
    val last=first.plusDays(6)
    const val recent="2026-12-07T10:05:00.000Z"
    const val older="2026-12-07T09:00:00.000Z"
    fun data():JSONObject{
        val days=JSONArray()
        for(i in 0..6){
            val stamp:Any=when(i){0->recent;1->older;else->JSONObject.NULL}
            days.put(JSONObject().put("date",first.plusDays(i.toLong()).toString()).put("lastObservedAt",stamp)
                .put("status",when(i){0->"partial";1->"stale";else->"unknown"}))
        }
        fun event(code:Any,title:String,seen:String,missing:Boolean,stale:Boolean)=JSONObject()
            .put("date",first.toString()).put("code",code).put("title",title).put("lastSeenAt",seen)
            .put("notSeenInLatest",missing).put("stale",stale)
        return JSONObject().put("source","Timewax").put("mode","browser-observation").put("complete",false)
            .put("start",first.toString()).put("end",last.toString()).put("fetchedAt",recent).put("days",days)
            .put("events",JSONArray().put(event("E123456","Synthetic site",recent,false,false))
                .put(event(JSONObject.NULL,"Synthetic service",older,true,true)))
    }
}
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TeamTimewaxObservationTest{
    private val first=SyntheticTimewaxObservation.first
    private val last=SyntheticTimewaxObservation.last
    private fun data()=SyntheticTimewaxObservation.data()
    private fun parse(json:JSONObject= data())=TimewaxObservationView.parse(json,first,last)
    @Test fun explicitCapabilitySelectsReadOnlyRouteAndRequiresActiveGrant(){
        val row=JSONObject().put("id","a".repeat(32)).put("name","Synthetic")
            .put("active",true).put("configured",true).put("enabled",true).put("sourceChanged",false)
        fun account()=TimewaxAccount.parse(JSONObject().put("accounts",JSONArray().put(row))).single()
        assertFalse(account().observationAvailable)
        assertTrue(timewaxPlanningPath(account(),first,last).startsWith("/api/admin/timewax?"))
        row.put("observationAvailable",true)
        assertTrue(timewaxPlanningPath(account(),first,last).startsWith("/api/admin/timewax-observation?"))
        row.put("enabled",false)
        assertThrows(IllegalArgumentException::class.java){timewaxPlanningPath(account(),first,last)}
    }
    @Test fun observationCoverageAndRetainedUncodedRowsNeverInventHoursOrCancellation(){
        val view=parse()
        assertEquals(7,view.days.size)
        assertEquals("partial",view.days.getValue(first).status)
        assertEquals("stale",view.days.getValue(first.plusDays(1)).status)
        assertEquals("Henüz doğrulanmadı",view.days.getValue(last).label(true))
        assertTrue(view.days.getValue(first.plusDays(1)).label(true).contains("plan görülmedi"))
        val coded=view.bookings.first();val retained=view.bookings.last()
        assertEquals("E123456 · Synthetic site",coded.title)
        assertEquals("Kodsuz plan · Synthetic service",retained.title)
        assertTrue(view.bookings.all{it.dateOnly&&it.startTime==null&&it.endTime==null&&it.start==first&&it.end==first})
        assertFalse(coded.observation!!.stale)
        assertTrue(retained.observation!!.stale)
        assertTrue(retained.observation!!.notSeenInLatest)
        assertTrue(retained.observation!!.warning.contains("önceki kayıt"))
        assertTrue(retained.period.contains("Saat bilgisi yok"))
    }
    @Test fun incompleteOrInvalidObservationCannotBecomeAConfirmedLegacyPlan(){
        fun reject(change:(JSONObject)->Unit){
            val d=data();change(d)
            assertThrows(IllegalArgumentException::class.java){parse(d)}
        }
        reject{it.put("complete",true)}
        reject{it.put("mode","browser-pilot")}
        reject{it.put("fetchedAt",JSONObject.NULL)}
        reject{it.getJSONArray("days").getJSONObject(0).put("date",last.toString())}
        reject{it.getJSONArray("days").getJSONObject(0).put("lastObservedAt",JSONObject.NULL)}
        reject{it.getJSONArray("events").getJSONObject(0).put("date",last.toString())}
        reject{it.getJSONArray("events").getJSONObject(0).put("hours",8)}
        reject{it.getJSONArray("events").getJSONObject(1).put("notSeenInLatest",false)}
        reject{it.getJSONArray("events").getJSONObject(0).put("lastSeenAt","invalid")}
        reject{it.getJSONArray("events").put(it.getJSONArray("events").getJSONObject(0))}
        assertThrows(IllegalArgumentException::class.java){TimewaxBooking.parse(data(),first,last)}
    }
    @Test fun unobservedWeekIsNotAnEmptyConfirmedSchedule(){
        val d=data().put("events",JSONArray()).put("fetchedAt",JSONObject.NULL)
        val days=d.getJSONArray("days")
        for(i in 0 until days.length())days.getJSONObject(i).put("status","unknown").put("lastObservedAt",JSONObject.NULL)
        val view=parse(d)
        assertNull(view.fetchedAt);assertTrue(view.bookings.isEmpty())
        assertTrue(view.days.values.all{it.label(true)=="Henüz doğrulanmadı"})
    }
}
