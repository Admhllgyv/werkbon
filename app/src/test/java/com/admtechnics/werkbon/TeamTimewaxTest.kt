package com.admtechnics.werkbon

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TeamTimewaxTest{
    @Test fun onlyActiveConfiguredAndCurrentGrantsAreAvailable(){
        val id="a".repeat(32)
        fun row(active:Boolean=true,configured:Boolean=true,enabled:Boolean=true,changed:Boolean=false)=
            JSONObject().put("id",id).put("name","Test").put("active",active).put("configured",configured).put("enabled",enabled).put("sourceChanged",changed)
        fun account(row:JSONObject)=TimewaxAccount.parse(JSONObject().put("accounts",JSONArray(listOf(row)))).single()
        assertTrue(account(row()).available)
        assertFalse(account(row(active=false)).available)
        assertFalse(account(row(configured=false)).available)
        assertFalse(account(row(enabled=false)).available)
        assertFalse(account(row(changed=true)).available)
    }
    @Test fun missingProviderNeverMakesAStaleGrantAvailable(){
        val row=JSONObject().put("id","a".repeat(32)).put("name","Synthetic").put("active",true).put("configured",true).put("enabled",true).put("sourceChanged",false)
        val data=JSONObject().put("configured",false).put("accounts",JSONArray(listOf(row)))
        val unavailable=TimewaxAccessSnapshot.parse(data)
        assertFalse(unavailable.configured);assertTrue(unavailable.available.isEmpty())
        assertEquals(1,TimewaxAccessSnapshot.parse(data.put("configured",true)).available.size)
        row.put("sourceChanged",true)
        assertTrue(TimewaxAccessSnapshot.parse(data).available.isEmpty())
    }
    @Test fun bookingsUseCalendarDaysNotWorkEntries(){
        val first=LocalDate.of(2026,12,1);val last=first.plusDays(30)
        val row=JSONObject().put("title","Synthetic plan").put("startDate","2026-12-07").put("endDate","2026-12-08").put("endAtDate","2026-12-08")
            .put("allDay",true).put("startTime",JSONObject.NULL).put("endTime",JSONObject.NULL)
        val json=JSONObject().put("source","Timewax").put("start",first.toString()).put("end",last.toString()).put("events",JSONArray(listOf(row)))
        val booking=TimewaxBooking.parse(json,first,last).single()
        assertTrue(booking.on(LocalDate.of(2026,12,8)))
        assertFalse(booking.on(LocalDate.of(2026,12,9)))
    }
    @Test fun onlyCurrentExactlyBoundActiveEmployeesAppearInPermissionList(){
        fun user(id:String,source:String,active:Boolean=true)=JSONObject().put("id",id.repeat(32)).put("apkSourceWorker",source).put("active",active)
        val users=listOf(user("a","Current"),user("b","Former"),user("c","Disabled",false),
            user("d","").put("name","Unbound"))
        assertEquals(setOf("a".repeat(32)),currentTimewaxIds(setOf("Current","Disabled","Unbound"),users))
    }
}
