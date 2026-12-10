package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.admtechnics.werkbon.ui.theme.getPrimaryColor
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Tests the native editor boundary with recorded OCR text; ML Kit recognition itself needs a device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiptOcrRegressionTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val label = "G26001 - Antwerpen"
    private val ocrText = "DATUM 04.12.2026\nSUBTOTAAL EUR 10,20\nBTW EUR 2,14\nTOTAAL EUR 12,34"
    private lateinit var fixture: AppState
    private val amountField get() = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("receipt-amount")))
    private val dateField get() = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("receipt-date")))

    @Before fun seed() {
        fixture = Store.defaults().copy(customers = listOf(Customer("GÖZEN", btw = "BE0123456789", rate = 32.0)),
            projects = listOf(Project("G26001", "Antwerpen", "GÖZEN")), categories = listOf("Parking"))
        Store.save(context, fixture)
        ExpenseStore.save(context, emptyMap())
    }

    @Test fun legacyExpensesKeepArbitraryIdsAndDefaultNewMetadata() {
        DataFiles.writeText(context, "werkbon_expenses.json", """{"2026-W48":[{"id":"team_old/submission","day":0,"project":"$label","category":"Parking","amount":7.25,"image":"old.jpg"}]}""")
        val loaded = ExpenseStore.load(context).getValue("2026-W48").single()
        assertEquals("team_old/submission", loaded.id)
        assertEquals("", loaded.receiptDate)
        assertEquals("", loaded.ocrText)
        ExpenseStore.save(context, mapOf("2026-W48" to listOf(loaded)))
        assertEquals(loaded, ExpenseStore.load(context).getValue("2026-W48").single())
    }

    @Test fun bookedBankPurchaseDateRoutesNewDraftToActualPreviousWeek() {
        val raw="SYNTHETIC STORE\n2 maart 2027\n€ -18,37\nBedrag splitsen\nIk herken deze verrichting niet\nDetails van de verrichting\nDEBITMASTERCARD-BETALING VIA Google Pay 28/02\nSYNTHETIC STORE 18,37 EUR KAART NR 0000"
        val fields=ReceiptFieldsParser.parse(raw)
        val initial=Expense("synthetic-date",0,label,"Parking",0.0,"")
        val draft=autofillNewReceipt(initial,initial,fields)
        assertEquals("2027-02-28",draft.receiptDate)
        assertEquals(18.37,draft.amount,.0001)
        val (week,allocated)=localReceiptAllocation("2027-W9",draft,true)
        assertEquals("2027-W8",week)
        assertEquals(6,allocated.day)
        assertEquals("2027-02-28",allocated.receiptDate)
        assertTrue(ExpenseStore.load(context).isEmpty())
    }

    @Test fun localMultiReadEvidenceSurvivesSavingAndNeverOverwritesManualFields(){
        val raw="DATUM 04.12.2026\nTOTAAL EUR 12,34"
        val other="DATUM 05.12.2026\nTOTAAL EUR 13,34"
        val result=ReceiptOcrEvidence.resolve(listOf(raw,other))
        val initial=Expense("synthetic-conflict",0,label,"Parking",7.25,"","2026-12-03")
        val edited=autofillNewReceipt(initial,initial,result)
        assertEquals(7.25,edited.amount,.001)
        assertEquals("2026-12-03",edited.receiptDate)
        ExpenseStore.save(context,mapOf("2026-W49" to listOf(edited)))
        val restored=ExpenseStore.load(context).getValue("2026-W49").single()
        assertEquals(edited,restored)
        val reread=ReceiptOcrEvidence.resolve(listOf(restored.ocrText)+restored.ocrAlternatives)
        assertTrue(reread.amountAmbiguous)
        assertTrue(reread.dateAmbiguous)
        assertNull(reread.amount)
        assertNull(reread.receiptDate)
    }

    @Test fun bookedUnverifiedPostingDateDoesNotAutofillDraft(){
        val raw="SYNTHETIC STORE\n9 december 2026\n€ -18,37\nBedrag splitsen\nIk herken deze verrichting niet\nDetails van de verrichting\nDEBITMASTERCARD-BETALING"
        val result=ReceiptOcrEvidence.resolve(listOf(raw))
        assertTrue(result.bankPurchaseDateUnverified)
        val draft=Expense("synthetic-posting",0,label,"Parking",0.0,"")
        val filled=autofillNewReceipt(draft,draft,result)
        assertEquals("",filled.receiptDate)
        assertEquals(18.37,filled.amount,.001)
    }

    @Test fun receiptMetadataRoundTripsWithoutChangingWorkAllocationOrImage() {
        val expense = Expense("team_approved_123", 0, label, "Parking", 12.34, "receipt.jpg", "2026-12-04", ocrText)
        ExpenseStore.save(context, mapOf("2026-W48" to listOf(expense)))
        assertEquals(expense, ExpenseStore.load(context).getValue("2026-W48").single())
    }

    @Test fun readingIsAProposalAndOnlyApplyThenSaveChangesVerifiedExpense() {
        val photo = File(receiptsDir(context), "receipt.jpg")
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).let { bitmap ->
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }; bitmap.recycle()
        }
        val photoBytes = photo.readBytes()
        val original = Expense("team_approved_123", 0, label, "Parking", 7.25, photo.name, "2026-11-23", ocrText)
        ExpenseStore.save(context, mapOf("2026-W48" to listOf(original)))
        val restore = StateRestorationTester(compose)
        restore.setContent { WerkbonTheme(getPrimaryColor("orange")) { ExpensesSection(fixture, "2026-W48", 0) } }
        compose.onNodeWithText("Parking").performClick()
        compose.onNodeWithText("Fotoğraftan okunanlar").performScrollTo().assertIsDisplayed()
        assertEquals(original, ExpenseStore.load(context).getValue("2026-W48").single())
        amountField.assertTextEquals("7.25")
        dateField.assertTextEquals("23.11.2026")
        compose.onNodeWithText("Okunan bilgileri kullan").performScrollTo()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/design/team-receipt-ocr-preview.png")
        compose.onNodeWithText("Okunan bilgileri kullan").performClick()
        compose.waitForIdle()
        amountField.assertTextEquals("12.34")
        dateField.assertTextEquals("04.12.2026")
        assertEquals(original, ExpenseStore.load(context).getValue("2026-W48").single())
        restore.emulateSavedInstanceStateRestore()
        amountField.assertTextEquals("12.34")
        dateField.assertTextEquals("04.12.2026")
        amountField.performScrollTo().performTextReplacement("98,76")
        dateField.performScrollTo().performTextReplacement("31.02.2026")
        compose.onNodeWithText("Kaydet").assertIsNotEnabled()
        dateField.performTextReplacement("04.12.2026")
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.waitForIdle()
        val saved = ExpenseStore.load(context).getValue("2026-W48").single()
        assertEquals(98.76, saved.amount, .0001)
        assertEquals("2026-12-04", saved.receiptDate)
        assertEquals(original.day, saved.day)
        assertEquals(original.image, saved.image)
        assertEquals(ocrText, saved.ocrText)
        assertArrayEquals(photoBytes, photo.readBytes())
    }

    @Test fun canonicalPortalReceiptEditIsSavedFromWerkbonWithoutPortalSession() {
        val original=Expense("team_"+"a".repeat(32),0,label,"Parking",7.25,"receipt.jpg","2026-11-23",ocrText)
        TeamCredentials.clear(context)
        val photo=DataFiles.resolve(context,"receipts/${original.image}")
        DataFiles.write(context,"receipts/${original.image}") { stream ->
            val bitmap=Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888)
            try { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,90,stream)) }
            finally { bitmap.recycle() }
        }
        val photoBytes=photo.readBytes()
        ExpenseStore.save(context,mapOf("2026-W48" to listOf(original)))
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { ExpensesSection(fixture,"2026-W48",0) } }
        compose.onNodeWithText("Parking").performClick()
        amountField.performScrollTo().performTextReplacement("98,76")
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Fişi düzenle").fetchSemanticsNodes().isEmpty()}
        assertEquals(listOf(original.copy(amount=98.76)),ExpenseStore.load(context).getValue("2026-W48"))
        assertTrue(TeamReceiptCorrection.pending(context))
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.requireImportAllowed(context,original.id)}
        assertArrayEquals(photoBytes,photo.readBytes())
    }

    @Test fun newWeeklyDraftAutofillsOnlyClearUntouchedFieldsAndRoutesByReceiptDate(){
        val initial=Expense("synthetic",0,"TEST - Site","Parking",0.0,"")
        val fields=ReceiptFields(12.34,java.time.LocalDate.of(2026,12,4),"synthetic OCR",currency="EUR")
        val filled=autofillNewReceipt(initial,initial,fields)
        assertEquals(12.34,filled.amount,.001)
        assertEquals("2026-12-04",filled.receiptDate)
        val (key,row)=localReceiptAllocation("2026-W48",filled,true)
        assertEquals("2026-W49",key)
        assertEquals(4,row.day)
        assertEquals("2026-W48" to filled,localReceiptAllocation("2026-W48",filled,false))
        val edited=initial.copy(amount=55.0,receiptDate="2026-11-23")
        assertEquals(edited.copy(ocrText=fields.rawText),autofillNewReceipt(edited,initial,fields))
        val uncertain=autofillNewReceipt(initial,initial,fields.copy(amountAmbiguous=true,dateAmbiguous=true))
        assertEquals(0.0,uncertain.amount,.001)
        assertEquals("",uncertain.receiptDate)
    }

    @Test fun ambiguousFieldsDoNotEraseVerifiedAmountOrReceiptDateOnApply() {
        val original = Expense("team_123", 0, label, "Parking", 8.50, "receipt.jpg", "2026-11-23")
        val proposal = ReceiptFieldsParser.parse("TOTAAL 12,34\nTOTAAL 25,00\nDATUM 04.12.2026\nDATUM 05.12.2026")
        val applied = expenseWithReceiptProposal(original, proposal)
        assertEquals(original.amount, applied.amount, .0001)
        assertEquals(original.receiptDate, applied.receiptDate)
        assertEquals(original.day, applied.day)
        assertEquals(original.id, applied.id)
    }

    @Test fun rawRecognitionCanBeInspectedWithoutApplyingOrSavingIt() {
        val original = Expense("manual", 0, label, "Parking", 7.25, "receipt.jpg")
        ExpenseStore.save(context, mapOf("2026-W48" to listOf(original)))
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) {
            AdmSheet("Fiş", {}) {
                ReceiptReadingPreview(ReceiptScanState.Ready(ReceiptFieldsParser.parse(ocrText)), null,
                    { error("Inspection must not apply the proposal") }, {})
            }
        } }
        compose.onNodeWithTag("receipt-raw-text").assertDoesNotExist()
        compose.onNodeWithText("Okunan metni göster").performScrollTo().performClick()
        compose.onNodeWithTag("receipt-raw-text").performScrollTo().assertTextEquals(ocrText)
        assertEquals(original, ExpenseStore.load(context).getValue("2026-W48").single())
        compose.onNodeWithText("Okunan metni gizle").performScrollTo().performClick()
        compose.onNodeWithTag("receipt-raw-text").assertDoesNotExist()
    }

    @Test fun bankDebitIsShownAsPositiveProposalAndPendingEvidenceSurvivesSaving() {
        // Synthetic merchant, no real account/card/reference or personal information.
        val bankText = """Detail
            |Voorbeeldwinkel
            |3 december 2026
            |€ -16,17
            |In behandeling
            |Bedrag splitsen
            |Ik herken deze verrichting niet
            |Details van de verrichting
            |BETALING DEBIT MASTERCARD VOORBEELDWINKEL
        """.trimMargin()
        val original = Expense("bank_review", 3, label, "Parking", 7.25, "bank.jpg", "2026-11-23", bankText)
        ExpenseStore.save(context, mapOf("2026-W49" to listOf(original)))
        compose.setContent { WerkbonTheme(getPrimaryColor("orange")) { ExpensesSection(fixture, "2026-W49", 3) } }
        compose.onNodeWithText("Parking").performClick()
        compose.onNodeWithText("Banka işleminden okunanlar").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Gider önerisi").assertExists()
        compose.onNodeWithText("beklemede", substring = true).performScrollTo().assertIsDisplayed()
        amountField.assertTextEquals("7.25")
        assertEquals(original, ExpenseStore.load(context).getValue("2026-W49").single())
        compose.onNodeWithText("Okunan bilgileri kullan").performScrollTo().performClick()
        compose.waitForIdle()
        amountField.assertTextEquals("16.17")
        dateField.assertTextEquals("03.12.2026")
        assertEquals(original, ExpenseStore.load(context).getValue("2026-W49").single())
        compose.onNodeWithText("Kaydet").performScrollTo().performClick()
        compose.waitForIdle()
        val saved = ExpenseStore.load(context).getValue("2026-W49").single()
        assertEquals(16.17, saved.amount, .0001)
        assertEquals("2026-12-03", saved.receiptDate)
        assertEquals(original.id, saved.id)
        assertEquals(original.day, saved.day)
        assertEquals(original.image, saved.image)
        assertTrue(ReceiptFieldsParser.parse(saved.ocrText).bankPending)
        compose.onNodeWithText("Parking").performClick()
        compose.onNodeWithText("Banka işleminden okunanlar").performScrollTo().assertIsDisplayed()
    }
}
