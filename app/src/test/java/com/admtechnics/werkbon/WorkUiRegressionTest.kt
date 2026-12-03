package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.admtechnics.werkbon.ui.theme.getPrimaryColor
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Verify the two explicit-save sheets persist real records, not just local draft state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkUiRegressionTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val projectLabel = "G26001 - Antwerpen"
    private val original = WorkEntry(0, projectLabel, "Adem", 420, 45, 945)
    private lateinit var fixture: AppState

    @Before fun seedData() {
        fixture = Store.defaults().copy(
            themeName = "orange",
            customers = listOf(Customer("GÖZEN", btw = "BE0123456789", rate = 32.0)),
            projects = listOf(Project("G26001", "Antwerpen", "GÖZEN")),
            workers = listOf(Worker("Adem", 25.0)), categories = listOf("Parking"),
            proformas = emptyList(), sentInvoices = emptyList(), billitApiKey = "", billitPartyId = ""
        )
        WeekNav.year = 2026; WeekNav.week = 48
        WeekStore.save(context, mapOf("2026-W48" to listOf(original)))
        ExpenseStore.save(context, emptyMap())
        Store.save(context, fixture)
    }

    private fun showMonday() {
        compose.setContent {
            WerkbonTheme(getPrimaryColor("orange")) { WerkbonScreen(fixture, "Werkbon") }
        }
        compose.onNodeWithText("Pazartesi").performClick()
        compose.waitForIdle()
    }

    @Test fun changingPauseOnlyPersistsAfterSavingTheWorkSheet() {
        showMonday()
        compose.onNodeWithText("Adem").performClick()
        compose.onNodeWithText("Mola").performClick()
        // The time sheet contains two numeric fields, hour then minute.
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("30")
        compose.onNodeWithText("Saati uygula").performClick()
        compose.waitForIdle()
        assertEquals("Changing the draft must not rewrite the saved record", original,
            WeekStore.load(context).getValue("2026-W48").single())
        compose.onNodeWithText("Kaydet").performClick()
        compose.waitForIdle()
        val stored = WeekStore.load(context).getValue("2026-W48").single()
        assertEquals(original.copy(pause = 30), stored)
        assertEquals(8.25, stored.hours(), .001)
        compose.onNodeWithText("Adem").performClick()
        compose.onNodeWithText("00:30").assertIsDisplayed()
    }

    @Test fun receiptSheetSavesCommaDecimalAmountWithoutChangingWorkRecords() {
        showMonday()
        compose.onNodeWithText("Fiş ekle").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("12,34")
        compose.waitForIdle()
        assertTrue("An unfinished receipt draft must not be stored", ExpenseStore.load(context).isEmpty())
        captureScreenRoboImage("build/outputs/design/15-receipt-editor.png")
        compose.onNodeWithText("Kaydet").performClick()
        compose.waitForIdle()
        val expense = ExpenseStore.load(context).getValue("2026-W48").single()
        assertEquals(12.34, expense.amount, .001)
        assertEquals(projectLabel, expense.project)
        assertEquals("Parking", expense.category)
        assertEquals(0, expense.day)
        assertTrue(expense.id.isNotBlank())
        assertEquals(original, WeekStore.load(context).getValue("2026-W48").single())
    }
}
