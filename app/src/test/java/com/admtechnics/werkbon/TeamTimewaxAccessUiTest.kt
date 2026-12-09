package com.admtechnics.werkbon

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.admtechnics.werkbon.ui.theme.getPrimaryColor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercises the production modal, actual touch hit targets and save/reopen flow.
 * The fake is only the portal boundary; the permission editor is not mocked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeamTimewaxAccessUiTest {
    @get:Rule val compose=createComposeRule()
    private val a="a".repeat(32)
    private val b="b".repeat(32)
    private val c="c".repeat(32)
    private val d="d".repeat(32)
    private class Portal:TimewaxAccessTransport{
        val a="a".repeat(32);val b="b".repeat(32);val c="c".repeat(32);val d="d".repeat(32)
        val enabled=linkedMapOf(a to false,b to false,c to false,d to true)
        val changed=mutableSetOf<String>()
        val writes=mutableListOf<JSONArray>()
        var configured=false
        var failSave=false
        var loads=0
        private fun snapshot()=JSONObject().put("configured",configured).put("accounts",JSONArray(
            listOf(a to "Synthetic first",b to "Synthetic second",c to "Former account",d to "Inactive account").map{(id,name)->
                JSONObject().put("id",id).put("name",name).put("active",id!=d)
                    .put("configured",configured).put("enabled",enabled.getValue(id))
                    .put("sourceChanged",id in changed||!configured&&enabled.getValue(id))
            }))
        override suspend fun load():JSONObject{loads++;return snapshot()}
        override suspend fun save(changes:JSONArray):JSONObject{
            writes.add(JSONArray(changes.toString()))
            if(failSave)error("Synthetic save rejected")
            for(i in 0 until changes.length()){
                val change=changes.getJSONObject(i);val id=change.getString("userId")
                check(enabled[id]==change.getBoolean("expectedEnabled"))
                enabled[id]=change.getBoolean("enabled");changed.remove(id)
            }
            return snapshot()
        }
    }
    private fun row(id:String)=compose.onNodeWithTag("timewax-access-"+id)
    private fun ready(id:String=a){
        compose.waitUntil(5_000){compose.onAllNodesWithTag("timewax-access-"+id).fetchSemanticsNodes().isNotEmpty()}
        compose.waitForIdle()
    }
    private fun waitClosed(){
        compose.waitUntil(5_000){compose.onAllNodesWithTag("timewax-access-"+a).fetchSemanticsNodes().isEmpty()}
        compose.waitForIdle()
    }
    private fun tapName(id:String){row(id).performScrollTo().performTouchInput{click(center)}}
    private fun tapBox(id:String){row(id).performScrollTo().performTouchInput{click(Offset(24f,center.y))}}
    @Test fun nameAndCheckboxTouchesSaveAndReopenWithoutAConfiguredSource(){
        val portal=Portal()
        compose.setContent {
            var open by remember{mutableStateOf(true)}
            WerkbonTheme(getPrimaryColor("orange")){
                AdmAction("Open access",{open=true})
                if(open)TeamTimewaxAccessEditor(portal,{open=false},{open=false},allowedUserIds=setOf(a,b,d))
            }
        }
        ready()
        row(a).assertIsOff();row(b).assertIsOff()
        compose.onNodeWithTag("timewax-access-"+c).assertDoesNotExist()
        compose.onNodeWithTag("timewax-access-"+d).assertDoesNotExist()
        compose.onNodeWithTag("timewax-save").assertIsNotEnabled()
        tapName(a);row(a).assertIsOn();row(b).assertIsOff()
        tapBox(b);row(b).assertIsOn()
        tapBox(b);row(b).assertIsOff()
        compose.onNodeWithTag("timewax-save").performScrollTo().performClick()
        waitClosed()
        compose.runOnIdle{
            assertTrue(portal.enabled.getValue(a));assertFalse(portal.enabled.getValue(b))
            assertEquals(1,portal.writes.single().length())
            assertEquals(a,portal.writes.single().getJSONObject(0).getString("userId"))
            assertTrue(portal.loads>=2)
        }
        compose.onNodeWithText("Open access").performClick();ready()
        row(a).assertIsOn();row(b).assertIsOff()
        tapBox(a);row(a).assertIsOff()
        tapName(b);row(b).assertIsOn()
        compose.onNodeWithTag("timewax-save").performScrollTo().performClick();waitClosed()
        compose.onNodeWithText("Open access").performClick();ready()
        row(a).assertIsOff();row(b).assertIsOn()
        compose.runOnIdle{
            assertFalse(portal.enabled.getValue(a));assertTrue(portal.enabled.getValue(b))
            assertEquals(2,portal.writes.last().length())
        }
    }
    @Test fun changedSourceRequiresNewSelectionAndFailedSaveKeepsTheDraft(){
        val portal=Portal().apply{configured=true;enabled[a]=true;changed.add(a);failSave=true}
        var saved=false
        compose.setContent{
            WerkbonTheme(getPrimaryColor("orange")){
                TeamTimewaxAccessEditor(portal,{}, {saved=true},onlyUserId=a)
            }
        }
        ready();row(a).assertIsOff()
        compose.onNodeWithTag("timewax-access-"+b).assertDoesNotExist()
        tapName(a);row(a).assertIsOn()
        compose.onNodeWithTag("timewax-save").performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Synthetic save rejected").fetchSemanticsNodes().isNotEmpty()}
        row(a).assertIsOn()
        compose.runOnIdle{
            assertFalse(saved);assertTrue(a in portal.changed)
            val sent=portal.writes.single().getJSONObject(0)
            assertTrue(sent.getBoolean("enabled"));assertTrue(sent.getBoolean("expectedEnabled"))
            portal.failSave=false
        }
        compose.onNodeWithTag("timewax-save").performScrollTo().performClick()
        compose.waitUntil(5_000){saved}
        compose.runOnIdle{assertTrue(portal.enabled.getValue(a));assertFalse(a in portal.changed)}
    }
}
