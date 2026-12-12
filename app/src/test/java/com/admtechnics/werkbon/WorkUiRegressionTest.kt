package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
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

    private fun chooseClock(hour:String,minute:String) {
        compose.onNodeWithText(if(hour.toInt()>=12)"12–23" else "00–11").performClick()
        compose.onNodeWithContentDescription("${hour.toInt()} saat").performClick()
        val value=minute.toInt()
        compose.onNodeWithContentDescription("${value/5*5} dakika").performClick()
        repeat(value%5){compose.onNodeWithContentDescription("Bir dakika artır").performClick()}
        compose.onNodeWithText("Tamam").performScrollTo().performClick()
    }

    private fun openDailyReceipts(){
        compose.onNodeWithText("Günün fişleri",substring=true).performScrollTo().performClick()
    }

    @Test fun teamCalendarTabsAndRecordSheetKeepTheHubMounted(){
        TeamCredentials.clear(context)
        compose.setContent {
            WerkbonTheme(getPrimaryColor("orange")){TeamHubScreen(fixture,{})}
        }
        compose.onNodeWithTag("team-calendar-timewax").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").assertExists()
        compose.onNodeWithText("Ekip durumu").assertExists()
        val status = compose.onNodeWithTag("weekly-summary").fetchSemanticsNode().boundsInRoot
        val refresh = compose.onNodeWithTag("team-portal-refresh").fetchSemanticsNode().boundsInRoot
        val portal = compose.onNodeWithTag("team-portal-link").fetchSemanticsNode().boundsInRoot
        val records = compose.onNodeWithTag("team-records-0").fetchSemanticsNode().boundsInRoot
        assertTrue(refresh.top >= status.bottom)
        assertEquals(refresh.top, portal.top, .01f)
        assertTrue(refresh.bottom <= records.top)
        compose.onNodeWithTag("team-records-0").assertExists()
        compose.onNodeWithTag("team-calendar-actual").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").assertDoesNotExist()
        compose.onNodeWithTag("team-records-0").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Kapat").assertIsDisplayed()
        compose.onNodeWithText("Ekip bağlantısı gerekli").assertExists()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithTag("team-records-0").assertIsDisplayed()
        compose.onNodeWithText("Ekip durumu").assertExists()
    }

    @Test fun firstOpenAfternoonSelectionKeepsTheExactHourAndMinute(){
        showMonday()
        compose.onNode(hasText(original.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Bitiş").performClick()
        compose.onNodeWithContentDescription("17 saat").performClick()
        compose.onNodeWithText("Tamam").performScrollTo().performClick()
        compose.onNodeWithText("17:45").assertIsDisplayed()
        compose.onNodeWithText("Başlangıç").performClick()
        chooseClock("07","02")
        compose.onNodeWithText("07:02").assertIsDisplayed()
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        assertEquals(original.copy(start=422,end=1065),WeekStore.load(context).getValue("2026-W48").single())
    }

    @Test fun managerKeepsAnOfflineCorrectionWithoutChangingTheOriginal() {
        val imported=original.copy(sourceId="team:"+"a".repeat(32))
        val before=TeamCorrectionSync.Located(mondayOf(2026,48),imported)
        val edited=before.copy(row=imported.copy(pause=35))
        WeekStore.save(context,mapOf("2026-W48" to listOf(imported)))
        TeamCorrectionSync.stageFromWerkbon(context,"https://portal.example.invalid",before,edited)
        TeamCorrectionSync.validate(context)
        assertTrue(TeamCorrectionSync.pending(context))
        assertTrue(TeamCorrectionSync.canDiscardQueued(context))
        TeamCorrectionSync.stageFromWerkbon(context,"https://portal.example.invalid",before,edited)
        assertEquals(listOf(imported),WeekStore.load(context).getValue("2026-W48"))
        TeamCorrectionSync.discardQueued(context)
        assertFalse(TeamCorrectionSync.pending(context))
        assertEquals(listOf(imported),WeekStore.load(context).getValue("2026-W48"))
    }

    @Test fun automaticInvoiceDraftCanBeSavedReopenedEditedAndDeletedWithoutIssuing() {
        compose.setContent {
            var state by remember { mutableStateOf(Store.load(context)) }
            WerkbonTheme(getPrimaryColor("orange")) {
                InvoicesScreen(state,{ changed -> Store.save(context,changed);state=Store.load(context) },"Faturalar")
            }
        }
        compose.waitForIdle()
        val draft=Store.load(context).invoiceDrafts.single()
        assertEquals(projectLabel,draft.project)
        assertNotNull(draft.origin)
        assertFalse(draft.vatConfirmed)
        assertTrue(Store.load(context).sentInvoices.isEmpty())
        fun open()=compose.onNodeWithTag("auto-invoice-"+draft.id).performScrollTo().performClick()
        open()
        compose.onNodeWithText("Referans ve açıklama").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("BE26… / E26…")).performTextInput("SYNTHETIC-REF")
        compose.onNodeWithText("Tamam").performScrollTo().performClick()
        compose.onNodeWithText("Taslak değişikliklerini kaydet").performScrollTo().performClick()
        assertEquals("SYNTHETIC-REF",Store.load(context).invoiceDrafts.single().reference)
        assertFalse(Store.load(context).invoiceDrafts.single().vatConfirmed)
        open()
        compose.onNodeWithText("SYNTHETIC-REF").assertExists()
        compose.onNodeWithText("BTW seçin").performScrollTo().performClick()
        compose.onNodeWithText("%21").performClick()
        compose.onNodeWithText("Taslak değişikliklerini kaydet").performScrollTo().performClick()
        open()
        val saved=Store.load(context).invoiceDrafts.single()
        assertEquals(draft.id,saved.id)
        assertEquals(21.0,saved.vatRate,0.0)
        assertTrue(saved.vatConfirmed)
        compose.onNodeWithText("%21").assertExists()
        compose.onNodeWithContentDescription("Otomatik taslağı sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        assertTrue(Store.load(context).invoiceDrafts.isEmpty())
        assertTrue(Store.load(context).sentInvoices.isEmpty())
        assertEquals(listOf(draft.origin!!.key),Store.load(context).suppressedInvoiceDrafts)
    }

    @Test fun proformaDraftUpdatesTheActivePdfAndCanBeDeleted() {
        compose.setContent {
            var state by remember { mutableStateOf(Store.load(context)) }
            WerkbonTheme(getPrimaryColor("orange")) {
                ProformaScreen(state,{ changed -> Store.save(context,changed);state=Store.load(context) },"Proforma",
                    writePdf={ _, file ->
                        PDDocument().use { document ->
                            document.addPage(PDPage())
                            document.documentInformation.title=java.util.UUID.randomUUID().toString()
                            document.save(file)
                        }
                    })
            }
        }
        compose.waitForIdle()
        assertTrue(Store.load(context).proformas.single().autoSource.isNotBlank())
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNodeWithText("Düzenle").performScrollTo().performClick()
        compose.onNodeWithText("BTW seçin").performScrollTo().performClick()
        compose.onNodeWithText("%0").performClick()
        compose.onNodeWithText("Değişiklikleri kaydet").performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("PDF hazırla").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("PDF hazırla").performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Görüntüle").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Kapat").performScrollTo().performClick()
        val draft=Store.load(context).proformas.single()
        assertNotNull(originalProformaPdf(context,draft))
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNodeWithText("Düzenle").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Açıklama (isteğe bağlı)")).performScrollTo().performTextInput("Synthetic revision")
        compose.onNodeWithText("Değişiklikleri kaydet").performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("PDF hazırla").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("PDF hazırla").performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Görüntüle").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Kapat").performScrollTo().performClick()
        val updated=Store.load(context).proformas.single()
        assertEquals(draft.id,updated.id)
        assertEquals("Synthetic revision",updated.note)
        assertNotEquals(draft.pdfId,updated.pdfId)
        assertNotNull(originalProformaPdf(context,draft))
        assertNotNull(originalProformaPdf(context,updated))
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNodeWithText("Sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        compose.waitForIdle()
        assertTrue(Store.load(context).proformas.isEmpty())
        assertNotNull(originalProformaPdf(context,draft))
        compose.onNodeWithText("Yenile").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(1,Store.load(context).proformas.size)
        assertNotEquals(draft.id,Store.load(context).proformas.single().id)
    }

    @Test fun workerManagementAddsPhoneAndRemovesUnusedWorkerWithoutHidingHistory() {
        TeamCredentials.clear(context)
        compose.setContent {
            var state by remember { mutableStateOf(Store.load(context)) }
            WerkbonTheme(getPrimaryColor("orange")) {
                SettingsScreen(state,{ changed -> Store.save(context,changed);state=Store.load(context) },"Ayarlar")
            }
        }
        compose.onNodeWithText("Çalışanlar").performScrollTo().performClick()
        compose.onNodeWithText("Çalışan ekle").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Çalışan adı")).performTextInput("Synthetic new worker")
        compose.onNode(hasSetTextAction() and hasText("+32… / +31…")).performScrollTo().performTextInput("0470 00 00 12")
        compose.onNodeWithText("Çalışanı kaydet").performScrollTo().performClick()
        assertEquals("+32470000012",Store.load(context).workers.single { it.name=="Synthetic new worker" }.profile.phone)
        compose.onNode(hasSetTextAction() and hasText("+32470000012")).performScrollTo().performTextReplacement("0470 00 00 13")
        compose.onNodeWithText("Kişisel bilgileri kaydet").performScrollTo().performClick()
        assertEquals("+32470000013",Store.load(context).workers.single { it.name=="Synthetic new worker" }.profile.phone)
        compose.onNodeWithText("Çalışanı sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        assertFalse(Store.load(context).workers.any { it.name=="Synthetic new worker" })
        compose.onNodeWithText(original.worker).performScrollTo().performClick()
        compose.onNodeWithText("Çalışanı sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        assertFalse(Store.load(context).workers.single { it.name==original.worker }.profile.active)
        assertEquals(original,WeekStore.load(context).getValue("2026-W48").single())
        compose.onNodeWithText(original.worker).assertDoesNotExist()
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
        compose.onNode(hasText(initial.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Çalışan").performClick()
        compose.onNodeWithText(second.name).performClick()
        compose.onNodeWithText("Proje").performClick()
        compose.onNodeWithText(TeamProjectKeys.label(other)).performClick()
        compose.onNodeWithText("Mola").performClick()
        chooseClock("00","30")
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        val changed=WeekStore.load(context).getValue("2026-W48").single()
        assertEquals(initial.copy(worker=second.name,project=TeamProjectKeys.label(other),
            start=420,pause=30,end=945),changed)
        compose.onNode(hasText(second.name) and hasContentDescription("Düzenle")).performScrollTo().performClick()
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
        compose.onNode(hasText(original.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Başlangıç").performClick()
        chooseClock("05","30")
        compose.onNodeWithText("Bitiş").performClick()
        chooseClock("17","00")
        compose.onNodeWithText("Mola").performClick()
        chooseClock("01","00")
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.onNodeWithText("Test bağlantısı koptu.").assertExists()
        assertEquals(listOf(imported,manual),WeekStore.load(context).getValue("2026-W48"))
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.waitForIdle()
        val corrected=imported.copy(start=330,end=1020,pause=60)
        assertEquals(setOf(manual,corrected),WeekStore.load(context).getValue("2026-W48").toSet())
        compose.onNode(hasText(original.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Çalışma kaydını sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        compose.waitForIdle()
        assertEquals(listOf(manual),WeekStore.load(context).getValue("2026-W48"))
    }

    @Test fun missingPortalRouteStillSavesEditedBreakInRealWerkbonSheet(){
        val imported=original.copy(sourceId="team:"+"a".repeat(32))
        WeekStore.save(context,mapOf("2026-W48" to listOf(imported)))
        val portal=object:TeamCorrectionSync.Transport{
            override val session=TeamConnection("https://portal.example.invalid","synthetic","Synthetic")
            override fun requireCurrent(){}
            override suspend fun json(path:String,method:String,body:org.json.JSONObject?):org.json.JSONObject{
                check(method=="GET"&&path.endsWith("/werkbon"))
                throw TeamApi.HttpFailure(404,"Sayfa bulunamadı.","Sayfa bulunamadı.")
            }
        }
        compose.setContent{WerkbonTheme(getPrimaryColor("orange")){
            WerkbonScreen(fixture,"Werkbon",correctImported={ctx,before,replacement->
                TeamCorrectionSync.changeUsing(ctx,portal,before,replacement)
            })
        }}
        compose.onNodeWithText("Pazartesi").performClick()
        compose.onNode(hasText(original.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Mola").performClick()
        chooseClock("01","45")
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Çalışmayı düzenle").fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithText("Değişiklik telefona kaydedildi.",substring=true).assertExists()
        compose.onNodeWithText("Portal eşitlemesini tekrar dene").assertExists()
        assertEquals(listOf(imported.copy(pause=105)),WeekStore.load(context).getValue("2026-W48"))
        assertTrue(TeamCorrectionSync.pendingLocalSaved(context))
        assertTrue(TeamCorrectionSync.pending(context))
        TeamCorrectionSync.discardQueued(context)
        assertEquals(listOf(imported),WeekStore.load(context).getValue("2026-W48"))
    }

    @Test fun changingPauseOnlyPersistsAfterSavingTheWorkSheet() {
        showMonday()
        compose.onNode(hasText(original.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Mola").performClick()
        compose.onNodeWithTag("work-clock").assertIsDisplayed()
        compose.onNodeWithText("Çalışmayı düzenle").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        captureScreenRoboImage("build/outputs/design/17-pause-picker.png")
        chooseClock("00","30")
        compose.waitForIdle()
        assertEquals("Changing the draft must not rewrite the saved record", original,
            WeekStore.load(context).getValue("2026-W48").single())
        compose.onNodeWithText("Kaydet").performClick()
        compose.waitForIdle()
        val stored = WeekStore.load(context).getValue("2026-W48").single()
        assertEquals(original.copy(pause = 30), stored)
        assertEquals(8.25, stored.hours(), .001)
        compose.onNode(hasText(original.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("00:30").assertIsDisplayed()
    }

    @Test fun workAndReceiptFormsUseRecentProjectsAndKeepTheDaysReceiptDefault(){
        val recent=Project("ZZ-TEST","Synthetic Zulu site",fixture.customers.single().name)
        val recentLabel=TeamProjectKeys.label(recent)
        fixture=fixture.copy(projects=fixture.projects+recent)
        Store.save(context,fixture)
        ProjectActivity.record(context,setOf(recentLabel))
        showMonday()
        compose.onNodeWithText("Çalışma ekle").performScrollTo().performClick()
        val radio=SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role,androidx.compose.ui.semantics.Role.RadioButton
        )
        fun verifyOrderAndSelectRecent(){
            val recentChoice=compose.onNode(radio and hasText(recentLabel))
            val oldChoice=compose.onNode(radio and hasText(projectLabel))
            recentChoice.assertIsDisplayed()
            oldChoice.assertIsDisplayed()
            assertTrue("Most recently used project must be above the older project",
                recentChoice.fetchSemanticsNode().boundsInRoot.top < oldChoice.fetchSemanticsNode().boundsInRoot.top)
            recentChoice.performClick()
            compose.waitForIdle()
        }
        compose.onNode(hasTestTag("work-project-picker") and hasText(recentLabel)).assertIsDisplayed()
        compose.onNodeWithTag("work-project-picker").performClick()
        verifyOrderAndSelectRecent()
        compose.onNode(hasContentDescription("Kapat") and SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Button
        )).performClick()
        openDailyReceipts()
        compose.onNodeWithText("Fiş ekle").performScrollTo().performClick()
        // The same old project also appears in the underlying day card. Scope the assertion to the picker.
        compose.onNode(hasTestTag("receipt-project-picker") and hasText(projectLabel)).assertIsDisplayed()
        compose.onNodeWithTag("receipt-project-picker").performClick()
        verifyOrderAndSelectRecent()
        compose.onNode(hasTestTag("receipt-project-picker") and hasText(recentLabel)).assertIsDisplayed()
        assertTrue(ExpenseStore.load(context).isEmpty())
        assertEquals(original,WeekStore.load(context).getValue("2026-W48").single())
    }

    @Test fun receiptSheetSavesCommaDecimalAmountWithoutChangingWorkRecords() {
        showMonday()
        openDailyReceipts()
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

    @Test fun weeklyReceiptSavesIntoItsActualDateAcrossWeeks(){
        showMonday()
        compose.onNodeWithText("Fiş ekle / tara").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("receipt-amount"))).performTextReplacement("12,34")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("receipt-date"))).performTextReplacement("04.12.2026")
        assertTrue(ExpenseStore.load(context).isEmpty())
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        val saved=ExpenseStore.load(context).getValue("2026-W49").single()
        assertEquals(4,saved.day)
        assertEquals("2026-12-04",saved.receiptDate)
        assertEquals(12.34,saved.amount,.001)
        assertTrue(ExpenseStore.load(context)["2026-W48"].orEmpty().isEmpty())
        assertEquals(original,WeekStore.load(context).getValue("2026-W48").single())
    }

    @Test fun conflictingOcrDoesNotPreventEditingTheReceiptAndUpdatingWeeklyFinance(){
        val photo=File(receiptsDir(context),"synthetic-conflict.jpg")
        val bitmap=Bitmap.createBitmap(20,40,Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            photo.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,90,it)) }
        } finally { bitmap.recycle() }
        val originalPhoto=photo.readBytes()
        val expense=Expense("synthetic-receipt",0,projectLabel,"Parking",3.0,photo.name,
            "2026-11-23","DATUM 23.11.2026\nTOTAAL EUR 10,00",listOf("DATUM 24.11.2026\nTOTAAL EUR 20,00"))
        val conflict=ReceiptOcrEvidence.resolve(listOf(expense.ocrText)+expense.ocrAlternatives)
        assertTrue(conflict.amountAmbiguous&&conflict.dateAmbiguous)
        ExpenseStore.save(context,mapOf("2026-W48" to listOf(expense)))
        showMonday()
        openDailyReceipts()
        compose.onNode(hasText("Parking") and hasContentDescription("Fişi düzenle") and
            hasAnyAncestor(hasTestTag("work-day-0"))).performScrollTo().performClick()
        compose.onNodeWithText("Birden fazla yerel okuma karşılaştırıldı.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Okunan bilgileri kullan").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("receipt-amount"))).performScrollTo().performTextReplacement("12,34")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("receipt-date"))).performScrollTo().performTextReplacement("25.11.2026")
        compose.onNodeWithText("Kaydet").performScrollTo().assertIsEnabled().performClick()
        val saved=ExpenseStore.load(context).getValue("2026-W48").single()
        assertEquals(12.34,saved.amount,.001)
        assertEquals("2026-11-25",saved.receiptDate)
        assertEquals(expense.ocrAlternatives,saved.ocrAlternatives)
        assertArrayEquals(originalPhoto,photo.readBytes())
        val work=WeekStore.load(context).getValue("2026-W48")
        assertEquals(listOf(original),work)
        assertEquals(268.34,WeeklyFinance.plan(fixture,2026,48,work,listOf(saved)).sources.single().subtotal,.001)
    }

    @Test fun startTimeUsesCircularPickerAndCancelsWithoutSaving() {
        showMonday()
        compose.onNode(hasText(original.worker) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Başlangıç").performClick()
        compose.onNodeWithTag("work-clock").assertIsDisplayed()
        compose.onNodeWithText("Çalışmayı düzenle").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        captureScreenRoboImage("build/outputs/design/16-time-picker.png")
        chooseClock("05","30")
        compose.onNodeWithText("05:30").assertIsDisplayed()
        compose.onNodeWithText("Çalışmayı düzenle").assertIsDisplayed()
        compose.onNodeWithText("Mola").performClick()
        compose.onNodeWithTag("work-clock").assertIsDisplayed()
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

    @Test fun androidSendsVerifiedHoursDespiteAnUnmatchedHistoricProject() {
        val project = fixture.projects.single()
        val key = "a".repeat(64)
        val userId = "b".repeat(32)
        val worker = original.worker
        val user = org.json.JSONObject().put("id", userId).put("apkSourceWorker", worker).put("active", true)
        val bindings = listOf(TeamProjectKeys.Binding(key, "portal-project", project.code, project.name, project.customerName))
        WeekStore.save(context, mapOf("2026-W48" to listOf(original),
            "2026-W47" to listOf(original.copy(project = "Unknown historical project"))))
        val batch = TeamCatalogSync.mirrorPayloads(context, fixture, listOf(user), mapOf(worker to userId),
            bindings, "https://portal.example.invalid")
        assertEquals(1, batch.deferred)
        val request = batch.requests.single()
        assertTrue(request.getBoolean("partial"))
        assertEquals(userId, request.getJSONObject("worker").getString("userId"))
        assertEquals(1, request.getJSONArray("work").length())
        val row = request.getJSONArray("work").getJSONObject(0)
        assertEquals("2026-11-23", row.getString("workDate"))
        assertEquals(key, row.getString("projectKey"))
        assertEquals(45, row.getInt("breakMinutes"))
        assertEquals(2, WeekStore.load(context).values.flatten().size)
    }

    @Test fun werkbonShowsWorkerTotalsOnlyForTheSelectedWeek() {
        WeekStore.save(context, mapOf(
            "2026-W48" to listOf(original, original.copy(day = 1, pause = 0, end = 660),
                original.copy(day = 1, worker = "Worker B", pause = 30, end = 570)),
            "2026-W47" to listOf(original.copy(worker = "Other week"))
        ))
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { WerkbonScreen(fixture, "Werkbon") } }
        compose.onNodeWithText("Çalışanların haftalık saatleri").assertIsDisplayed()
        compose.onNodeWithText(original.worker).assertExists()
        compose.onNodeWithText("Worker B").assertExists()
        compose.onNodeWithText("12 sa").assertExists()
        compose.onNodeWithText("Other week").assertDoesNotExist()
    }

    @Test fun summaryStartsWeeklyAndSeparatesEmployeeEarningsFromCompanyRevenue() {
        val tuesday = original.copy(day = 1, pause = 0, end = 660)
        WeekStore.save(context, mapOf("2026-W48" to listOf(original, tuesday), "2026-W47" to listOf(original.copy(pause = 0, end = 480))))
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { OzetScreen(fixture, "Özet") } }
        compose.onNodeWithText("Günlük çalışma").assertDoesNotExist()
        compose.onNodeWithText("Maaş hedefi").assertDoesNotExist()
        compose.onNodeWithText("Sabit maaş karşılığı").assertDoesNotExist()
        compose.onNodeWithText("Kazanç").assertExists()
        compose.onNodeWithText("ADM katkısı").assertExists()
        compose.onNodeWithText("€384,00").assertExists()
        compose.onNodeWithText("Çalışanların haftalık ücretleri").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("12 sa · €25,00 / saat").assertExists()
        compose.onAllNodesWithText("€300,00").onFirst().assertExists()
        compose.onNodeWithText("Çalışma kayıtlarını göster").assertDoesNotExist()
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNode(hasText("23 Kasım 2026", substring = true)).assertExists()
        compose.onNode(hasText("24 Kasım 2026", substring = true)).assertExists()
        compose.onAllNodesWithText("Gün toplamı").assertCountEquals(2)
        captureScreenRoboImage("build/outputs/design/18-weekly-details.png")
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithText("Aylık").performScrollTo().performClick()
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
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
        compose.onAllNodesWithText("€256,00").assertCountEquals(2)
        compose.onAllNodesWithText("€200,00").onFirst().assertExists()
        compose.onNodeWithText("€276,00").assertExists()
        compose.onNodeWithText("Proje kazancı nasıl hesaplanıyor?").assertExists()
        compose.onNodeWithText("Belgeler ve faturalar").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Haftalık çalışma ve fiş geçmişi").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Haftanın fişleri").assertDoesNotExist()
        val week=compose.onNodeWithText("2026 · Hafta 48")
        week.performScrollTo().performClick()
        compose.onNodeWithText("Haftanın fişleri").performScrollTo().assertIsDisplayed()
        week.performScrollTo().performClick()
        compose.onNodeWithText("Haftanın fişleri").assertDoesNotExist()
        week.performScrollTo().performClick()
        compose.onAllNodesWithText("€56,00").onFirst().assertExists()
        captureScreenRoboImage("build/outputs/design/19-project-details.png")
        compose.onNodeWithText("Projeyi sil").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Faturalar").performScrollTo().performClick()
        compose.onNodeWithText(invoice.invoiceNumber).performClick()
        compose.onNodeWithText("Fatura aktarım kaydı").assertIsDisplayed()
        compose.onNodeWithText("Faturanın PDF’si ve gönderim/ödeme durumu Billit’ten takip edilir.").assertExists()
    }

    @Test fun dashboardProjectOpensOnlyItsOwnWerkbonActions(){
        val second=Project("TEST-B","Synthetic second site",fixture.customers.single().name)
        val secondLabel=TeamProjectKeys.label(second)
        val local=fixture.copy(projects=fixture.projects+second)
        WeekStore.save(context,mapOf("2026-W48" to listOf(original,original.copy(project=secondLabel,day=1))))
        Store.save(context,local)
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { DashboardScreen(local,{}) } }
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onAllNodesWithText("Güncel PDF oluştur").assertCountEquals(1)
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithText("Werkbon PDF").performScrollTo().performClick()
        compose.onAllNodesWithText("Güncel PDF oluştur").assertCountEquals(2)
    }

    @Test fun existingProjectCodeCanBeEditedWithoutChangingStoredHours(){
        compose.setContent {
            var state by remember { mutableStateOf(Store.load(context)) }
            WerkbonTheme(getPrimaryColor("orange")) {
                ProjectsScreen(state){changed->Store.save(context,changed);state=Store.load(context)}
            }
        }
        compose.onNodeWithContentDescription("Projeyi düzenle · G26001").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("G26001")).performScrollTo().performTextReplacement("TEST-NEW")
        compose.onNodeWithText("Değişiklikleri kaydet").performScrollTo().performClick()
        assertEquals("TEST-NEW",Store.load(context).projects.single().code)
        assertEquals("TEST-NEW",resolveProject(Store.load(context),projectLabel)?.code)
        assertEquals(listOf(original),WeekStore.load(context).getValue("2026-W48"))
        compose.onNodeWithText("TEST-NEW · Antwerpen").performScrollTo().assertExists()
    }

    @Test fun projectHistoryGroupsReceiptsAfterTheirOwnWeekIncludingReceiptOnlyWeek(){
        val work=reportWork(mapOf("2026-W48" to listOf(original)))
        val costs=reportExpenses(mapOf("2026-W47" to listOf(Expense("older",0,projectLabel,"Parking",3.0,"")),
            "2026-W48" to listOf(Expense("current",1,projectLabel,"Hotel",20.0,""))))
        val groups=projectHistoryWeeks(work,costs)
        assertEquals(listOf(48,47),groups.map{it.week})
        assertEquals(listOf(original),groups.first().work.map{it.entry})
        assertEquals(listOf("current"),groups.first().expenses.map{it.expense.id})
        assertTrue(groups.last().work.isEmpty())
        assertEquals(listOf("older"),groups.last().expenses.map{it.expense.id})
    }

    @Test fun projectHistoryOpensTheRecordedWorkerAndExactWorkHours() {
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { WerkbonApp(fixture,initialTab=3) {} } }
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
        TeamCredentials.clear(context)
        compose.onNodeWithText("Werkbon’da düzenle / sil").performScrollTo().performClick()
        compose.onNodeWithText("Mola").performClick()
        chooseClock("00","30")
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        assertEquals(original.copy(pause=30),WeekStore.load(context).getValue("2026-W48").single())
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
