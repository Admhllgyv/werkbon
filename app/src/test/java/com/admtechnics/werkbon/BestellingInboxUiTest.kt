package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.admtechnics.werkbon.ui.theme.getPrimaryColor
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Production Compose invoice screen and mailbox sheet. Synthetic read-only
 * boundary only; no Billit POST, Gmail credentials, or real messages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BestellingInboxUiTest {
    @get:Rule val compose=createComposeRule()
    private val ctx get()=ApplicationProvider.getApplicationContext<Context>()
    private val customer=Customer("Synthetic BE",btw="BE0000000000",rate=32.0,
        workflow=CustomerWorkflow(bestellingRequired=true,bestellingMailTracking=true))
    private val project=Project("E123456","Synthetic site",customer.name)
    private val label=TeamProjectKeys.label(project)
    private val record=Proforma("synthetic-p",label,"01/12/2026",emptyList(),year=2026,week=48,subtotal=256.0,customerVat=customer.btw)
    private val order=Bestelling("BE000001",project.code,48,256.0)
    private val source=BestellingMailSource("synthetic","1","Bestelling.pdf","2026-12-07T08:00:00Z",
        "orders@example.test",listOf(customer.name),"Synthetic",500)
    private val candidate=BestellingMailCandidate(source,order,pdfSha256="a".repeat(64))
    private val full=BestellingInbox.Snapshot(configured=true,candidates=listOf(candidate))
    private lateinit var fixture:AppState
    private inner class Portal:BestellingInboxUiPort {
        override val snapshot=MutableStateFlow(BestellingInbox.Snapshot())
        var next=full
        var refreshes=0
        var verifies=0
        var reject=false
        override suspend fun refresh(){refreshes++;snapshot.value=next}
        override suspend fun verify(expected:BestellingMailMatch):BestellingMailMatch {
            verifies++
            if(reject)error("Synthetic PDF changed")
            return BestellingInbox.requireMatchingReview(Store.load(ctx),snapshot.value,expected)
        }
    }
    @Before fun seed(){
        ctx.filesDir.listFiles().orEmpty().forEach{it.deleteRecursively()}
        fixture=Store.defaults().copy(customers=listOf(customer),projects=listOf(project),workers=listOf(Worker("Synthetic worker",20.0)),
            proformas=listOf(record),sentInvoices=emptyList(),invoiceDrafts=emptyList(),billitApiKey="",billitPartyId="")
        WeekNav.year=2026;WeekNav.week=48
        WeekStore.save(ctx,mapOf("2026-W48" to listOf(WorkEntry(0,label,"Synthetic worker",420,45,945))))
        ExpenseStore.save(ctx,emptyMap())
        Store.save(ctx,fixture)
    }
    private fun show(port:Portal){
        compose.setContent{
            var current by remember{mutableStateOf(fixture)}
            WerkbonTheme(getPrimaryColor("orange")){
                InvoicesScreenWithInbox(current,{current=it;Store.save(ctx,it)},"Faturalar",port)
            }
        }
        compose.onNodeWithText("Bestelling e-postaları").performScrollTo().performClick()
        compose.onNodeWithTag("bestelling-refresh").performScrollTo().performClick()
        compose.waitForIdle()
    }
    private fun select()=compose.onNodeWithTag("bestelling-select-"+source.key)
    private fun send()=compose.onNodeWithText("Faturayı Billit'e gönder")
    @Test fun requiredOrderCannotBeIssuedWithOnlyATypedReference(){
        val portal=Portal()
        portal.next=BestellingInbox.Snapshot(configured=true)
        show(portal)
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithText("Proje seçin").performScrollTo().performClick()
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role,androidx.compose.ui.semantics.Role.RadioButton
        )).performClick()
        compose.onNodeWithText("Referans ve açıklama").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("BE26… / E26…")).performTextInput(order.reference)
        compose.onNodeWithText("Tamam").performScrollTo().performClick()
        send().performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(order.reference).assertExists()
        assertTrue(Store.load(ctx).sentInvoices.isEmpty())
        assertNull(BillitInvoiceJournal.read(ctx))
    }

    @Test fun mailboxRefreshSelectAndExplicitReviewReachInvoiceConfirmationWithoutSending(){
        val portal=Portal()
        show(portal)
        select().performScrollTo().assertIsEnabled().performTouchInput{click(center)}
        compose.waitUntil(5_000){compose.onAllNodesWithText("Sipariş kontrolü").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Çalışma yılı: 2026").assertExists()
        compose.onNodeWithText("PDF'de çalışma yılı yok; çalışma yılını doğrulayın.").assertExists()
        compose.onNodeWithTag("bestelling-review-confirm").performScrollTo().assertIsOff()
        compose.onNodeWithText("Bestelling tutarını kullan").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("bestelling-review-confirm").performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText("Kontrolü tamamla").performScrollTo().performClick()
        send().performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Faturayı kontrol edin").assertExists()
        compose.onAllNodesWithText(order.reference).onLast().assertExists()
        compose.onNodeWithText("Onayla ve gönder").assertIsEnabled()
        compose.runOnIdle{
            assertEquals(1,portal.refreshes);assertEquals(1,portal.verifies)
            assertTrue(Store.load(ctx).sentInvoices.isEmpty())
            assertNull(BillitInvoiceJournal.read(ctx))
            assertEquals(listOf(record),Store.load(ctx).proformas)
        }
        // Never press the final send control.
    }
    @Test fun failedVerificationKeepsInboxOpenAndIncompleteScanKeepsManualFallback(){
        val portal=Portal().apply{reject=true}
        show(portal)
        select().performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Synthetic PDF changed").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Sipariş kontrolü").assertDoesNotExist()
        compose.runOnIdle{portal.reject=false;portal.next=full.copy(truncated=true)}
        compose.onNodeWithTag("bestelling-refresh").performScrollTo().performClick()
        compose.waitForIdle()
        select().assertDoesNotExist()
        compose.onNodeWithText("Bestelling PDF seç").performScrollTo().assertIsEnabled()
        compose.runOnIdle{
            assertEquals(1,portal.verifies)
            assertTrue(Store.load(ctx).sentInvoices.isEmpty());assertNull(BillitInvoiceJournal.read(ctx))
        }
    }
    @Test fun changingMailboxAfterSelectionRevokesReviewAndDisablesInvoice(){
        val portal=Portal()
        show(portal)
        select().performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Sipariş kontrolü").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("bestelling-review-confirm").performScrollTo().performClick()
        compose.runOnIdle{portal.snapshot.value=full.copy(candidates=listOf(candidate.copy(pdfSha256="b".repeat(64))))}
        compose.waitForIdle()
        compose.onNodeWithTag("bestelling-review-confirm").assertIsNotEnabled()
        compose.onNodeWithText("Kontrolü tamamla").performScrollTo().performClick()
        send().performScrollTo().assertIsNotEnabled()
        compose.runOnIdle{assertTrue(Store.load(ctx).sentInvoices.isEmpty());assertNull(BillitInvoiceJournal.read(ctx))}
    }
}
