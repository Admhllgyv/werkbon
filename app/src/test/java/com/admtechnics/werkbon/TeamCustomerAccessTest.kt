package com.admtechnics.werkbon

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TeamCustomerAccessTest {
    private fun row(key:String,selected:Boolean,count:Int)=JSONObject().put("key",key)
        .put("kind",key.substringBefore(":")).put("label",key.substringAfter(":"))
        .put("selected",selected).put("activeCount",count).put("projectLabels",JSONArray())
    private fun data(vararg rows:JSONObject)=JSONObject().put("revision","a".repeat(64)).put("groups",JSONArray(rows.toList()))
    @Test fun exactCustomerNamesAndRetiredGrantsRemainDistinct(){
        val snapshot=TeamCustomerAccessSnapshot.parse(data(row("customer:Test BE",true,0),
            row("customer:Test NL",false,2),row("project:local",true,1)))
        assertEquals(setOf("customer:Test BE","project:local"),snapshot.selectedKeys)
        assertEquals(0,snapshot.groups.first().activeCount)
    }
    @Test fun malformedOrDuplicatedSnapshotCannotBeSaved(){
        assertThrows(IllegalArgumentException::class.java){
            TeamCustomerAccessSnapshot.parse(data(row("customer:Test",true,1),row("customer:Test",false,1)))
        }
        assertThrows(IllegalArgumentException::class.java){
            TeamCustomerAccessSnapshot.parse(data(row("customer:Test",false,0)))
        }
    }
}
