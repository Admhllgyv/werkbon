package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.admtechnics.werkbon.ui.theme.getPrimaryColor
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import java.io.File

/** Financial UI checks with isolated local data. Never confirms an external Billit request. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FinanceUiRegressionTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val projectLabel = "G26001 - Antwerpen"
    private lateinit var fixture: AppState

    @Before fun seedData() {
        fixture = Store.defaults().copy(
            themeName = "orange",
            customers = listOf(Customer("GÖZEN", "Voorbeeldstraat", "12", "3500", "Hasselt", "BE", "BE0123456789", 32.0)),
            projects = listOf(Project("G26001", "Antwerpen", "GÖZEN")),
            workers = listOf(Worker("Adem", 25.0)),
            proformas = emptyList(), sentInvoices = emptyList(), billitApiKey = "", billitPartyId = ""
        )
        WeekNav.year = 2026; WeekNav.week = 48
        WeekStore.save(context, mapOf("2026-W48" to listOf(WorkEntry(0, projectLabel, "Adem", 420, 45, 945))))
        ExpenseStore.save(context, emptyMap())
        Store.save(context, fixture)
    }

    private fun showInvoices(state: AppState = fixture) {
        Store.save(context, state)
        compose.setContent {
            var current by remember { mutableStateOf(state) }
            WerkbonTheme(getPrimaryColor("orange")) {
                InvoicesScreen(current, { current = it; Store.save(context, it) }, "Faturalar")
            }
        }
        compose.onNodeWithText("Proje seçin").performScrollTo().performClick()
        compose.onNodeWithText(projectLabel).performClick()
        compose.waitForIdle()
    }

    @Test fun directWeeklyGozenInvoiceNeedsNoOrderPdfAndShowsReviewFirst() {
        showInvoices(fixture.copy(customers = fixture.customers.map { it.copy(proformaRequired = false) }))
        compose.onNodeWithText("Proformasız").assertExists()
        val draft=Store.load(context).invoiceDrafts.single()
        assertNotNull(draft.origin)
        compose.onNodeWithText("Faturayı Billit'e gönder").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("BTW seçin").performScrollTo().performClick()
        compose.onNodeWithText("BTW verlegd").performClick()
        compose.onNodeWithText("Faturayı Billit'e gönder").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Faturayı kontrol edin").assertIsDisplayed()
        compose.onNodeWithText("Billit sandbox'a aktarılacak").assertIsDisplayed()
        compose.onNodeWithText("Onayla ve gönder").assertIsEnabled()
        assertTrue("Opening the review sheet must not create/send an invoice", Store.load(context).sentInvoices.isEmpty())
        // Intentionally do not click 'Onayla ve gönder'.
    }

    @Test fun renamedProjectWorkAndReceiptsUseOneEditableWeeklyProforma(){
        val oldLabel="G26001 - Old synthetic site"
        WeekStore.save(context,mapOf("2026-W48" to listOf(
            WorkEntry(0,projectLabel,"Adem",420,45,945),WorkEntry(1,oldLabel,"Adem",420,45,945))))
        ExpenseStore.save(context,mapOf("2026-W48" to listOf(Expense("old-cost",1,oldLabel,"Parking",10.0,""))))
        compose.setContent {
            var current by remember { mutableStateOf(fixture) }
            WerkbonTheme(getPrimaryColor("orange")) {
                ProformaScreen(current,{current=it;Store.save(context,it)},"Proforma")
            }
        }
        compose.waitForIdle()
        assertEquals(522.0,Store.load(context).proformas.single().subtotal,.001)
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNodeWithText("Proforma ayrıntıları").assertIsDisplayed()
        compose.onNodeWithText("Onay bekliyor",substring=true).assertDoesNotExist()
        compose.onNodeWithText("Düzenle").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Proformayı düzenle").assertIsDisplayed()
        assertEquals(oldLabel,WeekStore.load(context)["2026-W48"]!![1].project)
    }
    @Test fun oldUnsentCustomerSnapshotCanBeRepairedFromTheActualEditButton(){
        val old=Proforma("old-vat",projectLabel,"03/12/2026",listOf(ProformaItem("Uren",8.0,32.0)),
            year=2026,week=48,subtotal=256.0,customerVat="NL000000000B01",vatRate=21.0)
        fixture=fixture.copy(proformas=listOf(old))
        Store.save(context,fixture)
        compose.setContent {
            var current by remember { mutableStateOf(fixture) }
            WerkbonTheme(getPrimaryColor("orange")) { ProformaScreen(current,{current=it;Store.save(context,it)},"Proforma") }
        }
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNodeWithText("Düzenle").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("BTW seçin").performScrollTo().performClick()
        compose.onNodeWithText("%0").performClick()
        compose.onNodeWithText("Müşteri bağlantısını güncelle ve kaydet").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(old.id,Store.load(context).proformas.single().id)
        assertEquals(fixture.customers.single().btw,Store.load(context).proformas.single().customerVat)
        assertEquals(0.0,Store.load(context).proformas.single().vatRate!!,.001)
    }
    @Test fun renamedProjectDirectInvoiceDraftUsesTheSameFullWeeklyTotal(){
        val oldLabel="G26001 - Old synthetic site"
        WeekStore.save(context,mapOf("2026-W48" to listOf(
            WorkEntry(0,projectLabel,"Adem",420,45,945),WorkEntry(1,oldLabel,"Adem",420,45,945))))
        ExpenseStore.save(context,mapOf("2026-W48" to listOf(Expense("old-cost",1,oldLabel,"Parking",10.0,""))))
        showInvoices(fixture.copy(customers=fixture.customers.map{it.copy(proformaRequired=false)}))
        val draft=Store.load(context).invoiceDrafts.single()
        assertEquals(522.0,draft.origin!!.subtotal,.001)
        compose.onNodeWithText("BTW seçin").performScrollTo().performClick()
        compose.onNodeWithText("BTW verlegd").performClick()
        compose.onNodeWithText("Faturayı Billit'e gönder").performScrollTo().assertIsEnabled()
        assertTrue(Store.load(context).sentInvoices.isEmpty())
    }
    @Test fun aPreviouslyInvoicedProjectWeekDisablesTheSendAction() {
        val invoice = SentInvoice("2026W48-01-001", "03/12/2026", "GÖZEN", projectLabel, 256.0,
            workYear = 2026, workWeek = 48, workProjectCode = "G26001", workCustomerVat = "BE0123456789")
        showInvoices(fixture.copy(sentInvoices = listOf(invoice)))
        compose.onNodeWithText("Faturayı Billit'e gönder").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Bu çalışma daha önce faturalanmış: 2026W48-01-001.").assertExists()
        assertEquals(1, Store.load(context).sentInvoices.size)
    }

    @Test fun werkbonPdfOffersAProjectSpecificManualProformaAction() {
        var selected by mutableStateOf(false)
        compose.setContent {
            WerkbonTheme(getPrimaryColor("orange")) {
                PdfActionDialog(File(context.cacheDir,"synthetic.pdf"),onCreateProforma={selected=true}){}
            }
        }
        compose.onNodeWithText("Görüntüle").assertExists()
        compose.onNodeWithText("İndir ve kaydet").assertExists()
        compose.onNodeWithText("Paylaş").assertExists()
        compose.onNodeWithText("Manuel proforma oluştur").performScrollTo().performClick()
        compose.runOnIdle{assertTrue(selected)}
    }

    @Test fun cachedProformaReopensItsOriginalPdfAndOffersAllActions() {
        // Robolectric 4.13 has no PdfDocument JNI/shadow. Native Android PDF creation
        // needs a device check; this test verifies the real cached-PDF/history UI.
        val record = Proforma("pdf-fixture", projectLabel, "03/12/2026",
            listOf(ProformaItem("Uren", 8.0, 32.0)), year = 2026, week = 48, subtotal = 256.0)
        fixture = fixture.copy(proformas = listOf(record))
        Store.save(context, fixture)
        val file = File(context.filesDir, "proforma_pdfs/Proforma_${record.id}.pdf")
        file.parentFile?.mkdirs()
        PDDocument().use { document ->
            document.addPage(PDPage(PDRectangle.A4))
            document.save(file)
        }
        val originalBytes = file.readBytes()
        compose.setContent {
            var current by remember { mutableStateOf(fixture) }
            WerkbonTheme(getPrimaryColor("orange")) {
                ProformaScreen(current, { current = it; Store.save(context, it) }, "Proforma")
            }
        }
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNodeWithText("Proforma ayrıntıları").assertIsDisplayed()
        compose.waitUntil(5_000){compose.onAllNodesWithText("PDF işlemleri").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("PDF işlemleri").performScrollTo().performClick()
        compose.onNodeWithText("Görüntüle").assertIsDisplayed()
        compose.onNodeWithText("İndir ve kaydet").assertIsDisplayed()
        compose.onNodeWithText("Paylaş").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/13-pdf-actions.png")
        compose.onNodeWithText("Kapat").performClick()
        compose.onNodeWithText(projectLabel).performScrollTo().performClick()
        compose.onNodeWithText("Proforma ayrıntıları").assertIsDisplayed()
        compose.waitUntil(5_000){compose.onAllNodesWithText("PDF işlemleri").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("PDF işlemleri").performScrollTo().performClick()
        compose.onNodeWithText("Görüntüle").assertIsDisplayed()
        assertArrayEquals("Reopening must preserve the exact original PDF", originalBytes, file.readBytes())
        assertEquals(listOf(record), Store.load(context).proformas)
    }
    @Test fun anOptedOutCustomerKeepsLegacyStatementButGetsNoNewProforma(){
        val legacy=Proforma("legacy-direct",projectLabel,"03/12/2026",emptyList(),year=2026,week=48,subtotal=256.0)
        fixture=fixture.copy(customers=fixture.customers.map{it.copy(proformaRequired=false)},proformas=listOf(legacy))
        Store.save(context,fixture)
        compose.setContent{
            var current by remember{mutableStateOf(fixture)}
            WerkbonTheme(getPrimaryColor("orange")){ProformaScreen(current,{current=it;Store.save(context,it)},"Proforma")}
        }
        compose.onNodeWithText("doğrudan fatura akışını kullanın.",substring=true).assertExists()
        compose.onNodeWithText("Onay bekliyor",substring=true).assertDoesNotExist()
        compose.onNodeWithText("Bestelling e-postaları").assertDoesNotExist()
        assertEquals(listOf(legacy),Store.load(context).proformas)
    }

}
