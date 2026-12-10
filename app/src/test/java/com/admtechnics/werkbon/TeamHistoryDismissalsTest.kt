package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TeamHistoryDismissalsTest {
    @Test fun historyClearIsPortalKindAndRevisionScopedAndDoesNotTouchLedger(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val url="https://portal.example.test"
        val cancelled=JSONObject().put("id","synthetic-source").put("status","cancelled").put("revision",2)
        val rejected=JSONObject().put("id","synthetic-other").put("status","rejected").put("revision",1)
        val revised=JSONObject(cancelled.toString()).put("revision",3)
        val submitted=JSONObject(cancelled.toString()).put("status","submitted")
        val work=WeekStore.load(ctx)
        TeamHistoryDismissals.dismiss(ctx,url,listOf("work" to cancelled,"whatsapp" to rejected))
        assertEquals(listOf(revised,submitted,rejected),
            TeamHistoryDismissals.visible(ctx,url,"work",listOf(cancelled,revised,submitted,rejected)))
        assertEquals(listOf(cancelled),TeamHistoryDismissals.visible(ctx,"https://other.example.test","work",listOf(cancelled)))
        assertEquals(listOf(cancelled),TeamHistoryDismissals.visible(ctx,url,"whatsapp",listOf(cancelled,rejected)))
        assertThrows(IllegalArgumentException::class.java){
            TeamHistoryDismissals.dismiss(ctx,url,listOf("work" to submitted))
        }
        val payload=JSONObject().put("entries",JSONArray(listOf(cancelled,revised))).put("unmapped",JSONArray(listOf(rejected)))
        val counts=TeamOperationCounts(0,0,0,0,4,history=payload,correctionCount=1)
        assertEquals(2,counts.visibleReturned(ctx,url))
        assertEquals(work,WeekStore.load(ctx))
        assertFalse(TeamLocalWorkAuthority.decided(ctx,"team:synthetic-source"))
        TeamHistoryDismissals.validate(ctx)
    }
}
