package com.admtechnics.werkbon

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.admtechnics.werkbon.ui.theme.getPrimaryColor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeamTimewaxObservationUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualReadOnlyCalendarShowsRetainedAndUnverifiedDays(){
        val first=SyntheticTimewaxObservation.first;val last=SyntheticTimewaxObservation.last
        val account=TimewaxAccount("a".repeat(32),"Synthetic worker",true,true,true,false,true)
        val requests=mutableListOf<String>()
        compose.setContent{
            WerkbonTheme(getPrimaryColor("orange")){
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    TeamTimewaxCalendar(TeamConnection("https://example.test","synthetic","Synthetic"),listOf(account),first,last,
                        loadPlan={requests.add(it);SyntheticTimewaxObservation.data()})
                }
            }
        }
        compose.waitUntil(5_000){compose.onAllNodesWithTag("timewax-day-"+first).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("timewax-day-"+first).performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithTag("timewax-observation-warning").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("timewax-coverage").assertTextEquals("Kısmi okuma")
        compose.onNodeWithTag("timewax-observation-warning").assertTextContains("Son okumada görülmedi",substring=true)
        // The same title is intentionally visible in the period list and in the sheet.
        compose.onAllNodesWithTag("timewax-observation-title").assertCountEquals(2)
        compose.onNode(hasTestTag("timewax-observation-title") and hasText("Kodsuz plan · Synthetic service")).assertExists()
        compose.onNodeWithText("Saat ekle").assertDoesNotExist()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithTag("timewax-coverage").fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithTag("timewax-day-"+last).performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithTag("timewax-coverage").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("timewax-coverage").assertTextEquals("Henüz doğrulanmadı")
        compose.runOnIdle{assertEquals(listOf(timewaxPlanningPath(account,first,last)),requests)}
    }
}
