package com.admtechnics.werkbon

import android.content.Context
import java.io.File
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import androidx.compose.runtime.*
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

    @Test fun managerCreatesEditsAndDeletesSundayWorkWithSyncPausedAndNoPortal() {
        val second=Worker("Synthetic worker",22.0)
        val other=Project("TEST-2","Synthetic site","GÖZEN")
        val local=fixture.copy(workers=fixture.workers+second,projects=fixture.projects+other)
        Store.save(context,local)
        WeekStore.save(context,emptyMap())
        TeamCredentials.clear(context)
        TeamRestoreGate.pauseBeforeRestore(context)
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { WerkbonScreen(local,"Werkbon") } }
        compose.onNodeWithText("Pazar gününü göster").performScrollTo().performClick()
        compose.onNodeWithText("Pazar").performScrollTo().performClick()
        compose.onNodeWithText("Çalışma ekle").performScrollTo().performClick()
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        val initial=WeekStore.load(context).getValue("2026-W48").single()
        assertEquals(6,initial.day)
        compose.onNodeWithText(initial.worker).performScrollTo().performClick()
        compose.onNodeWithText("Çalışan").performClick()
        compose.onNodeWithText(second.name).performClick()
        compose.onNodeWithText("Proje").performClick()
        compose.onNodeWithText(TeamProjectKeys.label(other)).performClick()
        compose.onNodeWithText("Mola").performClick()
        compose.onNodeWithText("00:30").performClick()
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        val changed=WeekStore.load(context).getValue("2026-W48").single()
        assertEquals(initial.copy(worker=second.name,project=TeamProjectKeys.label(other),
            start=420,pause=30,end=945),changed)
        compose.onNodeWithText(second.name).performScrollTo().performClick()
        compose.onNodeWithText("Çalışma kaydını sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        assertTrue(WeekStore.load(context).getValue("2026-W48").isEmpty())
    }

    @Test fun managerEditsAndCancelsImportedWorkInWerkbonAndCanRetryAConnectionFailure() {
        val imported=original.copy(sourceId="team:"+"a".repeat(32))
        val manual=original.copy(day=1)
        WeekStore.save(context,mapOf("2026-W48" to listOf(imported,manual)))
        var failOnce=true
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) {
            WerkbonScreen(fixture,"Werkbon",correctImported={ctx,before,replacement->
                if(failOnce){failOnce=false;error("Test bağlantısı koptu.")}
                TeamCorrectionSync.applyLocal(ctx,before,replacement?.let{TeamCorrectionSync.Located(before.date,it)})
            })
        } }
        compose.onNodeWithText("Pazartesi").performClick()
        compose.onNodeWithText("Adem").performClick()
        compose.onNodeWithText("Başlangıç").performClick()
        compose.onNodeWithText("05:30").performClick()
        compose.onNodeWithText("Bitiş").performClick()
        compose.onNodeWithText("17:00").performClick()
        compose.onNodeWithText("Mola").performClick()
        compose.onNodeWithText("01:00").performClick()
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.onNodeWithText("Test bağlantısı koptu.").assertExists()
        assertEquals(listOf(imported,manual),WeekStore.load(context).getValue("2026-W48"))
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.waitForIdle()
        val corrected=imported.copy(start=330,end=1020,pause=60)
        assertEquals(setOf(manual,corrected),WeekStore.load(context).getValue("2026-W48").toSet())
        compose.onNodeWithText("Adem").performClick()
        compose.onNodeWithText("Çalışma kaydını sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        compose.waitForIdle()
        assertEquals(listOf(manual),WeekStore.load(context).getValue("2026-W48"))
    }

    @Test fun changingPauseOnlyPersistsAfterSavingTheWorkSheet() {
        showMonday()
        compose.onNodeWithText("Adem").performClick()
        compose.onNodeWithText("Mola").performClick()
        compose.onNodeWithText("Hızlı seçim").assertIsDisplayed()
        compose.onNodeWithText("Çalışmayı düzenle").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        captureScreenRoboImage("build/outputs/design/17-pause-picker.png")
        compose.onNodeWithText("00:30").performClick()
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
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("receipt-amount"))).performTextReplacement("12,34")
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

    @Test fun startTimeSupportsExactMinutesAndQuickChoicesWithoutAKeyboard() {
        showMonday()
        compose.onNodeWithText("Adem").performClick()
        compose.onNodeWithText("Başlangıç").performClick()
        compose.onNodeWithText("Hızlı seçim").assertIsDisplayed()
        compose.onNodeWithText("Çalışmayı düzenle").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        captureScreenRoboImage("build/outputs/design/16-time-picker.png")
        compose.onNodeWithTag("work-time-Dakika").performClick()
        compose.onNode(hasClickAction() and hasText("03")).performClick()
        compose.onNodeWithText("Tamam").performClick()
        compose.onNodeWithText("07:03").assertIsDisplayed()
        compose.onNodeWithText("Başlangıç").performClick()
        compose.onNodeWithText("05:30").performClick()
        compose.onNodeWithText("05:30").assertIsDisplayed()
        compose.onNodeWithText("Çalışmayı düzenle").assertIsDisplayed()
        compose.onNodeWithText("Mola").performClick()
        compose.onNodeWithTag("work-time-Dakika").performClick()
        compose.onNode(hasClickAction() and hasText("03")).performClick()
        compose.onNode(hasContentDescription("Kapat") and SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Button
        )).performClick()
        compose.onNodeWithText("Çalışmayı düzenle").assertIsDisplayed()
        compose.onNodeWithText("00:45").assertIsDisplayed()
        compose.onNodeWithText("Bitiş").performClick()
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("Çalışmayı düzenle").assertIsDisplayed()
        assertEquals(original, WeekStore.load(context).getValue("2026-W48").single())
    }

    @Test fun summaryStartsWeeklyAndSeparatesEmployeeEarningsFromCompanyRevenue() {
        val tuesday = original.copy(day = 1, pause = 0, end = 660)
        WeekStore.save(context, mapOf("2026-W48" to listOf(original, tuesday), "2026-W47" to listOf(original.copy(pause = 0, end = 480))))
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { OzetScreen(fixture, "Özet") } }
        compose.onNodeWithText("Günlük çalışma").assertExists()
        compose.onNodeWithText("€384,00").assertExists()
        compose.onNodeWithText("Çalışanların haftalık ücretleri").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("12 sa · €25,00 / saat").assertExists()
        compose.onAllNodesWithText("€300,00").onFirst().assertExists()
        compose.onNodeWithText("Çalışma kayıtlarını göster").performScrollTo().performClick()
        compose.onNode(hasText("23 Kasım 2026", substring = true)).assertExists()
        compose.onNode(hasText("24 Kasım 2026", substring = true)).assertExists()
        compose.onAllNodesWithText("Gün toplamı").assertCountEquals(2)
        captureScreenRoboImage("build/outputs/design/18-weekly-details.png")
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithText("Aylık").performScrollTo().performClick()
        compose.onNodeWithText("Çalışma kayıtlarını göster").performScrollTo().performClick()
        compose.onNodeWithText("2026 · Hafta 47").assertExists()
        compose.onNodeWithText("2026 · Hafta 48").assertExists()
    }

    @Test fun cityOrderingPreservesHistoricalLabelsAndDoesNotUseCustomerAddress() {
        val state = fixture.copy(projects = listOf(
            Project("Z999", "ICI Paris XL", "GÖZEN", "Antwerpen"),
            Project("A111", "Kruidvat new", "GÖZEN", "Groningen"),
            Project("M222", "Hubo", "GÖZEN", "Best")
        ), customers = fixture.customers.map { it.copy(city = "Wrong customer city") })
        val oldLabel = "A111 - Kruidvat old"
        assertEquals(listOf("Z999 - ICI Paris XL", "M222 - Hubo", oldLabel),
            orderedProjectLabels(state, listOf(oldLabel, "M222 - Hubo", "Z999 - ICI Paris XL")))
        assertEquals("Legacy Amsterdam", projectCity(Project("OLD", "Legacy Amsterdam", "GÖZEN")))
    }

    @Test fun addingAProjectStoresItsCityAndDisplaysIt() {
        compose.setContent {
            var current by remember { mutableStateOf(fixture) }
            WerkbonTheme(getPrimaryColor("orange")) { ProjectsScreen(current) { current = it; Store.save(context, it) } }
        }
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Kruidvat")
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("Z999")
        compose.onAllNodes(hasSetTextAction())[2].performTextReplacement("Best")
        compose.onNodeWithText("Müşteri seçin").performClick()
        compose.onAllNodesWithText("GÖZEN").onLast().performClick()
        compose.onNodeWithText("Projeyi kaydet").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("Best", Store.load(context).projects.single { it.code == "Z999" }.city)
        compose.onNodeWithText("Best · GÖZEN").performScrollTo().assertIsDisplayed()
    }

    @Test fun editingAnExpenseCategoryRejectsDuplicatesAndKeepsHistoricalReceipts() {
        val initial = fixture.copy(categories = listOf("Synthetic parking", "Synthetic material"))
        val oldExpense = Expense("synthetic-category-history", 0, projectLabel, initial.categories.first(), 15.0, "")
        ExpenseStore.save(context,mapOf("2026-W48" to listOf(oldExpense)))
        compose.setContent {
            var current by remember { mutableStateOf(initial) }
            WerkbonTheme(getPrimaryColor("orange")) { SettingsScreen(current,{ current = it; Store.save(context,it) },"Ayarlar") }
        }
        compose.onNodeWithText("Gider kategorileri").performScrollTo().performClick()
        compose.onNodeWithText(initial.categories.first()).performClick()
        compose.onNodeWithText("Gider kategorisi").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/30-expense-category.png")
        compose.onNode(hasSetTextAction()).performTextReplacement(" synthetic material ")
        compose.onNodeWithText("Bu kategori zaten var.").assertIsDisplayed()
        compose.onNodeWithText("Kaydet").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement(" Synthetic transport ")
        compose.onNodeWithText("Kaydet").performClick()
        compose.onNodeWithText("Synthetic transport").assertIsDisplayed()
        assertEquals(listOf("Synthetic transport","Synthetic material"),Store.load(context).categories)
        assertEquals(oldExpense,ExpenseStore.load(context).getValue("2026-W48").single())
    }

    @Test fun projectFiguresDoNotSubtractReimbursedExpensesTwiceAndInvoiceLinkIsLocalHistory() {
        val invoice = SentInvoice("2026W47-01-001", "24/11/2026", "GÖZEN", projectLabel, 276.0,
            workYear = 2026, workWeek = 47, workProjectCode = "G26001", workCustomerVat = "BE0123456789")
        val state = fixture.copy(sentInvoices = listOf(invoice))
        ExpenseStore.save(context, mapOf("2026-W48" to listOf(Expense("parking", 0, projectLabel, "Parking", 20.0, ""))))
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { ProjectsScreen(state) {} } }
        compose.onNodeWithText("G26001 · Antwerpen").performScrollTo().performClick()
        compose.onNodeWithText("€256,00").assertExists()
        compose.onNodeWithText("€200,00").assertExists()
        compose.onNodeWithText("€276,00").assertExists()
        compose.onAllNodesWithText("€56,00").onFirst().assertExists()
        captureScreenRoboImage("build/outputs/design/19-project-details.png")
        compose.onNodeWithText("Projeyi sil").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Faturalar").performScrollTo().performClick()
        compose.onNodeWithText(invoice.invoiceNumber).performClick()
        compose.onNodeWithText("Fatura aktarım kaydı").assertIsDisplayed()
        compose.onNodeWithText("Faturanın PDF’si ve gönderim/ödeme durumu Billit’ten takip edilir.").assertExists()
    }

    @Test fun projectHistoryOpensTheRecordedWorkerAndExactWorkHours() {
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { ProjectsScreen(fixture) {} } }
        compose.onNodeWithText("G26001 · Antwerpen").performScrollTo().performClick()
        compose.onAllNodesWithText(original.worker).onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Toplam çalışma").assertIsDisplayed()
        compose.onAllNodes(hasText(original.worker) and hasText("07:00 – 15:45 · Mola 00:45")).onLast().performScrollTo().performClick()
        compose.onNodeWithText("Net çalışma").assertIsDisplayed()
        compose.onNodeWithText("Başlangıç").assertIsDisplayed()
        compose.onNodeWithText("Bitiş").assertIsDisplayed()
        compose.onNodeWithText("€256,00").assertIsDisplayed()
        compose.onNodeWithText("€200,00").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/28-project-history-work.png")
        assertEquals(original, WeekStore.load(context).getValue("2026-W48").single())
    }


    @Test fun oldWerkbonPdfLookupReadsRealFilesWithoutInventingGenerationRecords() {
        val directory = File(context.filesDir, "pdfs").apply { mkdirs() }
        val originalFile = File(directory, "Werkbon_W482026_G26001_-_Antwerpen.pdf")
        PDDocument().use { document -> document.addPage(PDPage()); document.save(originalFile) }
        val originalBytes = originalFile.readBytes()
        val before = DocumentStore.load(context)
        val legacy = existingLegacyWerkbonPdfs(context, listOf(projectLabel), { it == projectLabel }, emptyList())
        assertEquals(1, legacy.size)
        assertEquals(2026, legacy.single().year)
        assertEquals(48, legacy.single().week)
        assertEquals(originalFile.canonicalFile, legacy.single().file)
        assertArrayEquals(originalBytes, originalFile.readBytes())
        assertEquals(before, DocumentStore.load(context))

        val ambiguous = File(directory, "Werkbon_W482026_G26001_-_Antwerpen_West.pdf")
        originalFile.copyTo(ambiguous, overwrite = true)
        val first = "G26001 - Antwerpen (West)"
        val second = "G26001 - Antwerpen West"
        assertTrue(existingLegacyWerkbonPdfs(context, listOf(first, second), { it == first }, emptyList()).isEmpty())
    }


    @Test fun missingEmployeeRateStaysUnknownInsteadOfProducingFalseProfit() {
        val costs = workforceCosts(fixture.copy(workers = emptyList()), listOf(original))
        assertEquals(listOf("Adem"), costs.missingWorkers)
        assertNull(costs.lines.single().amount)
        assertNull(costs.lines.single().rate)
        assertEquals(8.0, costs.lines.single().hours, .001)
    }

}
