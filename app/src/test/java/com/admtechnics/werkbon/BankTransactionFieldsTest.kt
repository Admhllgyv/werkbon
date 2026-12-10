package com.admtechnics.werkbon

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

/** Synthetic bank-screen text only: no real account, card, reference, or account-holder data. */
class BankTransactionFieldsTest {
    private val ui = listOf("Bedrag splitsen", "Ik herken deze verrichting niet", "Details van de verrichting")

    private fun screen(
        amount: String = "€ -16,17",
        date: String = "3 december 2026",
        purchase: String = "BETALING DEBIT MASTERCARD Voorbeeld Markt",
        status: String = "",
        markers: List<String> = ui,
        details: String = ""
    ): String = listOf("Voorbeeld Markt", date, amount, status, markers.joinToString("\n"), purchase, details)
        .filter { it.isNotBlank() }.joinToString("\n")

    @Test fun pendingDebitPurchasesOfferPositiveExpenseWithoutChangingTheirCapturedStatus() {
        listOf("€ -16,17" to 16.17, "€-23,21" to 23.21).forEach { (text, expected) ->
            val result = ReceiptFieldsParser.parse(screen(amount = text, status = "In behandeling"))
            assertEquals(expected, result.amount!!, .0001)
            assertEquals(LocalDate.of(2026, 12, 3), result.receiptDate)
            assertTrue(result.bankTransaction)
            assertTrue(result.bankPending)
            assertFalse(result.bankIncoming)
            assertFalse(result.creditOrRefund)
            assertFalse(result.usedUnlabelledAmount)
            assertTrue(result.warnings.any { it.contains("pozitif gider önerisi") })
            assertTrue(result.warnings.any { it.contains("Görüntüde işlem beklemede") })
        }
    }

    @Test fun bookedDebitMastercardWithMatchingDetailAmountIsRead() {
        for (description in listOf("DEBITMASTERCARD-BETALING VIA Google Pay 04/12",
            "DEBITMASTERCARD-BETALING 04/12", "DEBIT MASTERCARD - BETALING")) {
            for (detail in listOf("SYNTHETIC STORE NL 18,37 EUR KAART NR 0000",
                "SYNTHETIC STORE NL 18, 37 EUR\nKAART NR 0000")) {
                val result = ReceiptFieldsParser.parse(screen("€ -18,37", "5 december 2026",
                    description, details = "$detail\nREF TEST VAL. 05-12"))
                assertEquals(18.37, result.amount!!, .0001)
                assertEquals(LocalDate.of(2026, 12, 5), result.receiptDate)
                assertFalse(result.bankPending)
                assertFalse(result.amountAmbiguous)
            }
        }
        assertEquals(18.37, ReceiptFieldsParser.parse(screen("€ -18,37",
            purchase = "DEBITMASTERCARD-BETALING")).amount!!, .0001)
    }

    @Test fun bookedCardDetailsMustCorroborateTheExactSignedHeader() {
        val booked = "DEBITMASTERCARD-BETALING VIA Google Pay"
        for (detail in listOf("SYNTHETIC STORE 18,38 EUR KAART NR 0000",
            "SYNTHETIC STORE 18 EUR KAART", "SYNTHETIC STORE +18,37 EUR KAART",
            "SYNTHETIC STORE -18,37 EUR KAART", "SYNTHETIC STORE 18,37 EUR KOSTEN",
            "SYNTHETIC STORE 18,37 EUR KAART\nKOSTEN 1,00",
            "SYNTHETIC STORE 18,37 EUR KAART\nUSD 18,37",
            "SYNTHETIC STORE 18,37 EUR KAART\nTERUGBETALING")) {
            assertNull(detail, ReceiptFieldsParser.parse(screen("€ -18,37", purchase = booked, details = detail)).amount)
        }
        assertNull(ReceiptFieldsParser.parse(screen("€ 18,37", purchase = booked,
            details = "SYNTHETIC STORE 18,37 EUR KAART")).amount)
    }

    @Test fun bookedBancontactPurchaseUsesAgreeingNamedAndNumericDate() {
        val result = ReceiptFieldsParser.parse(screen("€ -49,00", "2 december 2026",
            "BANCONTACT-AANKOOP Voorbeeld Eethuis", details = "Categorie\nAndere uitgaven\n02/12/26"))
        assertEquals(49.0, result.amount!!, .0001)
        assertEquals(LocalDate.of(2026, 12, 2), result.receiptDate)
        assertTrue(result.bankTransaction)
        assertFalse(result.bankPending)
        assertFalse(result.dateAmbiguous)
    }

    @Test fun eachPairOfIndependentUiMarkersIdentifiesTheBankScreen() {
        listOf(ui.take(2), listOf(ui[0], ui[2]), ui.drop(1)).forEach { markers ->
            val result = ReceiptFieldsParser.parse(screen(markers = markers))
            assertTrue(result.bankTransaction)
            assertEquals(16.17, result.amount!!, .0001)
        }
        ui.forEach { marker ->
            val result = ReceiptFieldsParser.parse(screen(markers = listOf(marker, marker)))
            assertFalse(result.bankTransaction)
            assertNull(result.amount)
        }
    }

    @Test fun detectedBankScreenNeverFallsBackWhenPurchaseEvidenceIsMissing() {
        val missing = ReceiptFieldsParser.parse(screen(purchase = "Kaartgegevens"))
        assertTrue(missing.bankTransaction)
        assertNull(missing.amount)
        val labelled = ReceiptFieldsParser.parse(screen(amount = "€ 16,17", purchase = "TOTAAL EUR16,17"))
        assertTrue(labelled.bankTransaction)
        assertNull(labelled.amount)
        assertFalse(labelled.usedUnlabelledAmount)
    }

    @Test fun explicitlyIncomingAmountsAreNeverOfferedAsExpenses() {
        listOf("€ +16,17", "+16,17 EUR", "EUR+16,17").forEach { amount ->
            val result = ReceiptFieldsParser.parse(screen(amount = amount))
            assertTrue(amount, result.bankTransaction)
            assertTrue(amount, result.bankIncoming)
            assertNull(amount, result.amount)
            assertTrue(result.warnings.any { it.contains("Gelen tutar gider önerisine çevrilmedi") })
        }
        val noPurchase = ReceiptFieldsParser.parse(screen(amount = "€ +49,00", purchase = "BIJSCHRIJVING"))
        assertTrue(noPurchase.bankIncoming)
        assertNull(noPurchase.amount)
    }

    @Test fun unsignedAmountsStayUnknownInsteadOfAssumingAnOutflow() {
        listOf("€ 16,17", "16,17 EUR", "EUR16,17").forEach { amount ->
            val result = ReceiptFieldsParser.parse(screen(amount = amount))
            assertTrue(result.bankTransaction)
            assertFalse(result.bankIncoming)
            assertNull(result.amount)
        }
    }

    @Test fun refundsAndCreditNotesStayBlockedEvenWithPurchaseWording() {
        listOf("REFUND", "REFUNDED", "CREDITNOTA", "CREDIT MEMO", "TERUGBETALING", "TERUGSTORTING", "RESTITUTIE", "STORNO").forEach { label ->
            val result = ReceiptFieldsParser.parse(screen(details = label))
            assertTrue(label, result.bankTransaction)
            assertTrue(label, result.creditOrRefund)
            assertNull(label, result.amount)
        }
        assertNull(ReceiptFieldsParser.parse(screen(details = "ONTVANGEN")).amount)
        assertNull(ReceiptFieldsParser.parse(screen(details = "INKOMEND")).amount)
    }

    @Test fun balancesStatementsTransfersAndCashWithdrawalsAreNotCardPurchaseProposals() {
        listOf("SALDO", "BALANCE", "BANKAFSCHRIFT", "REKENINGAFSCHRIFT", "REKENINGUITTREKSEL", "REKENINGOVERZICHT",
            "TRANSACTIEOVERZICHT", "VERRICHTINGENOVERZICHT", "STATEMENT", "OVERSCHRIJVING", "OVERBOEKING", "TRANSFER", "SEPA", "GELDOPNAME", "CASH WITHDRAWAL").forEach { label ->
            val result = ReceiptFieldsParser.parse(screen(details = label))
            assertTrue(label, result.bankTransaction)
            assertNull(label, result.amount)
        }
    }

    @Test fun foreignMissingAndMixedCurrencyNeverBecomeEuroExpenses() {
        listOf("USD -16,17", "£ -16,17", "-16,17").forEach { amount ->
            assertNull(amount, ReceiptFieldsParser.parse(screen(amount = amount)).amount)
        }
        val mixed = ReceiptFieldsParser.parse(screen(details = "USD16,17"))
        assertEquals("MIXED", mixed.currency)
        assertNull(mixed.amount)
        listOf("CAD", "JPY", "AUD", "CNY", "INR", "¥", "₹").forEach { currency ->
            val result = ReceiptFieldsParser.parse(screen(details = "Valuta $currency"))
            assertEquals(currency, "MIXED", result.currency)
            assertNull(currency, result.amount)
        }
    }

    @Test fun conflictingAmountsOrOppositeSignsStayAmbiguousEvenWithAClearHeader() {
        listOf("€ -49,00", "Kosten 1,00", "€ 10,00", "€ +16,17").forEach { extra ->
            val result = ReceiptFieldsParser.parse(screen(details = extra))
            assertTrue(extra, result.amountAmbiguous)
            assertNull(extra, result.amount)
        }
        val repeated = ReceiptFieldsParser.parse(screen(details = "€ -16,17"))
        assertEquals(16.17, repeated.amount!!, .0001)
        assertFalse(repeated.amountAmbiguous)
    }

    @Test fun malformedOrUnsignedMoneyCannotBypassExplicitOutflowRequirement() {
        listOf("€ --16,17", "€ -+16,17", "€ (16,17)", "€ -16,17 €", "€ -0,00").forEach { amount ->
            assertNull(amount, ReceiptFieldsParser.parse(screen(amount = amount)).amount)
        }
    }

    @Test fun bankIntegerAndSplitOrTruncatedCentsNeverBecomeAWholeEuroProposal() {
        listOf("EUR −20", "€ -16", "€ -16\n,17", "€ -16,\n17", "€ -16,1").forEach { amount ->
            assertNull(amount, ReceiptFieldsParser.parse(screen(amount = amount)).amount)
        }
        listOf("€ 10", "€ -10,1", "EUR -10\n,17").forEach { incompleteDetail ->
            assertNull(incompleteDetail, ReceiptFieldsParser.parse(screen(details = incompleteDetail)).amount)
        }
        // Explicit integer totals on ordinary receipts retain their existing behavior.
        assertEquals(20.0, ReceiptFieldsParser.parse("TE BETALEN EUR20").amount!!, .0001)
    }

    @Test fun aNamedHeaderCannotOverrideConflictingTransactionDates() {
        listOf("03/12/26", "DATUM 3 december 2026", "2026-12-03").forEach { otherDate ->
            val result = ReceiptFieldsParser.parse(screen(date = "2 december 2026", details = otherDate))
            assertNull(otherDate, result.receiptDate)
            assertTrue(otherDate, result.dateAmbiguous)
        }
        val numericOnly = ReceiptFieldsParser.parse(screen(date = "02/12/26"))
        assertNull(numericOnly.receiptDate)
        assertTrue(numericOnly.dateAmbiguous)
    }

    @Test fun bankSpecificInterpretationDoesNotChangePaperReceiptRefundsOrDates() {
        val negative = ReceiptFieldsParser.parse("TOTAAL EUR -16,17\nCARD EUR16,17")
        assertNull(negative.amount)
        assertTrue(negative.creditOrRefund)
        assertFalse(negative.bankTransaction)
        assertNull(ReceiptFieldsParser.parse("CREDITNOTA\nTOTAAL EUR16,17").amount)
        val ordinaryDate = ReceiptFieldsParser.parse("2 december 2026\n02/12/26\nTOTAL EUR49,00")
        assertNull(ordinaryDate.receiptDate)
        assertTrue(ordinaryDate.dateAmbiguous)
        assertFalse(ordinaryDate.bankTransaction)
        assertEquals(49.0, ReceiptFieldsParser.parse("DATUM 02/12/26\nTOTAAL EUR49,00").amount!!, .0001)
    }

    @Test fun reparsingStoredOcrRetainsBankInterpretationWithoutSavingExtraSensitiveFields() {
        val raw = screen(status = "In behandeling")
        val first = ReceiptFieldsParser.parse(raw)
        assertEquals(raw, first.rawText)
        assertEquals(first, ReceiptFieldsParser.parse(first.rawText))
        val ordinary = ReceiptFields(12.0, LocalDate.of(2026, 12, 3), "")
        assertFalse(ordinary.bankTransaction)
        assertFalse(ordinary.bankPending)
        assertFalse(ordinary.bankIncoming)
    }
}
