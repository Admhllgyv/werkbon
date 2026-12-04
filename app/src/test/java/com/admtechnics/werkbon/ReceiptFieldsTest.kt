package com.admtechnics.werkbon

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ReceiptFieldsTest {
    @Test fun dutchGrossTotalWinsOverSubtotalTaxAndCash() {
        val result = ReceiptFieldsParser.parse("""
            SUPERMARKT
            Datum 04-12-2026 18:20
            Subtotaal EUR 100,00
            BTW 21% EUR 21,00
            TOTAAL INCL BTW EUR 121,00
            Contant EUR 150,00
            Wisselgeld EUR 29,00
        """.trimIndent())
        assertEquals(121.0, result.amount!!, .0001)
        assertEquals(LocalDate.of(2026, 12, 4), result.receiptDate)
        assertFalse(result.amountAmbiguous)
    }

    @Test fun turkishThousandsAndAccentedLabelsAreReadWithoutTakingVat() {
        val result = ReceiptFieldsParser.parse("Tarih 04.12.2026\nAra Toplam 1.000,00\nKDV 200,00\nGENEL TOPLAM 1.200,00 EUR")
        assertEquals(1200.0, result.amount!!, .0001)
        assertEquals(LocalDate.of(2026, 12, 4), result.receiptDate)
    }

    @Test fun frenchNetAmountAndNamedMonthAreSupported() {
        val result = ReceiptFieldsParser.parse("DATE 4 décembre 2026\nTOTAL HT 10,00\nTVA 2,10\nNET À PAYER 12,10 €")
        assertEquals(12.1, result.amount!!, .0001)
        assertEquals(LocalDate.of(2026, 12, 4), result.receiptDate)
    }

    @Test fun englishGrandTotalAndDecimalPointAreSupported() {
        val result = ReceiptFieldsParser.parse("December 4, 2026\nSUBTOTAL 1,000.00\nTAX 210.00\nGRAND TOTAL EUR 1,210.00")
        assertEquals(1210.0, result.amount!!, .0001)
        assertEquals(LocalDate.of(2026, 12, 4), result.receiptDate)
    }

    @Test fun totalValueOnFollowingLineIsAccepted() {
        assertEquals(12.34, ReceiptFieldsParser.parse("TOTAAL\nEUR 12,34").amount!!, .0001)
        assertEquals(20.0, ReceiptFieldsParser.parse("TE BETALEN EUR 20").amount!!, .0001)
    }

    @Test fun explicitTotalAllowsOnlyOneEuroOnlyLineBeforeItsValue() {
        assertEquals(42.8, ReceiptFieldsParser.parse("TOTAAL\nEUR\n42,80").amount!!, .0001)
        assertEquals(42.8, ReceiptFieldsParser.parse("TOTAL\n€\n42,80").amount!!, .0001)
        assertEquals(20.0, ReceiptFieldsParser.parse("TE BETALEN\nEUR\n20").amount!!, .0001)
        assertNull(ReceiptFieldsParser.parse("TOTAAL\nEUR\nEUR\n42,80").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAAL\nEUR\nArtikel\n42,80").amount)
    }

    @Test fun attachedCurrencyAndDecimalWhitespaceDoNotChangeDateParsing() {
        assertEquals(12.34, ReceiptFieldsParser.parse("TOTAAL EUR12,34").amount!!, .0001)
        val result = ReceiptFieldsParser.parse("DATUM 04.12.2026\nTOTAAL EUR42, 80")
        assertEquals(42.8, result.amount!!, .0001)
        assertEquals(LocalDate.of(2026, 12, 4), result.receiptDate)
        assertEquals(1234.56, ReceiptFieldsParser.parse("TOTAAL EUR1.234, 56").amount!!, .0001)
        assertNull(ReceiptFieldsParser.parse("TOTAL USD12. 34").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAL EUR12,34\nUSD2.00").amount)
        assertNull(ReceiptFieldsParser.parse("DATUM 04. 12.2026\nTOTAAL EUR42, 80").receiptDate)
        assertTrue(ReceiptFieldsParser.parse("DATE 03/04/2026\nTOTAL EUR42, 80").dateAmbiguous)
    }

    @Test fun bedragNeedsAWholeLabelWithOnlyAMonetaryValue() {
        assertEquals(42.8, ReceiptFieldsParser.parse("BEDRAG 42,80").amount!!, .0001)
        assertEquals(42.8, ReceiptFieldsParser.parse("BEDRAG: EUR42, 80").amount!!, .0001)
        assertEquals(42.8, ReceiptFieldsParser.parse("BEDRAG\nEUR\n42,80").amount!!, .0001)
        assertNull(ReceiptFieldsParser.parse("BEDRAG KORTING EUR5,00").amount)
        assertNull(ReceiptFieldsParser.parse("BEDRAG PER ARTIKEL 42,80\nArtikel 4,50").amount)
        assertNull(ReceiptFieldsParser.parse("Artikel EUR2, 50\nArtikel EUR4, 50").amount)
        // A description containing BEDRAG is not promoted to an explicit total.
        assertTrue(ReceiptFieldsParser.parse("BEDRAG PER ARTIKEL EUR42,80").usedUnlabelledAmount)
    }

    @Test fun inbegrepenOnlyAllowsAGrossTotalAndNeverTaxOrSubtotalAlone() {
        assertEquals(42.8, ReceiptFieldsParser.parse("TOTAAL BTW INBEGREPEN EUR42,80").amount!!, .0001)
        assertNull(ReceiptFieldsParser.parse("BTW INBEGREPEN EUR7,43").amount)
        assertNull(ReceiptFieldsParser.parse("SUBTOTAAL BTW INBEGREPEN EUR42,80").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAAL EXCL BTW EUR42,80").amount)
    }

    @Test fun expandedLayoutsPreserveRefundAmbiguityAndTaxGuards() {
        listOf(
            "TOTAAL\nEUR\n-42, 80\nCARD EUR42,80",
            "TOTAAL\nEUR\n(42,80)\nCARD EUR42,80",
            "BEDRAG EUR-42,80\nCARD EUR42,80",
            "TOTAAL EUR42, 80-\nCARD EUR42,80"
        ).forEach { text ->
            val result = ReceiptFieldsParser.parse(text)
            assertNull(text, result.amount)
            assertTrue(text, result.creditOrRefund)
        }
        assertNull(ReceiptFieldsParser.parse("BTW\nEUR\nEUR2,14").amount)
        assertNull(ReceiptFieldsParser.parse("SUBTOTAAL\nEUR\nEUR100,00").amount)
        val ambiguous = ReceiptFieldsParser.parse("TOTAAL\nEUR\n42,80\nTOTAAL\nEUR\n50,00")
        assertNull(ambiguous.amount)
        assertTrue(ambiguous.amountAmbiguous)
    }

    @Test fun attachedSuffixCurrenciesRemainExplicitAndMixedValuesAreRejected() {
        assertEquals(12.34, ReceiptFieldsParser.parse("TOTAL 12,34EUR").amount!!, .0001)
        assertEquals("EUR", ReceiptFieldsParser.parse("TOTAL 12,34EUR").currency)
        listOf("USD", "GBP", "TRY", "TL", "CHF", "PLN", "RON", "DKK", "SEK", "NOK").forEach { currency ->
            assertNull(currency, ReceiptFieldsParser.parse("TOTAL 12,34$currency").amount)
        }
        val mixed = ReceiptFieldsParser.parse("TOTAL EUR12,34USD")
        assertEquals("MIXED", mixed.currency)
        assertNull(mixed.amount)
        // Currency abbreviations inside ordinary words are not standalone currency tokens.
        assertEquals(12.34, ReceiptFieldsParser.parse("EURONET\nRONDE\nTOTAL EUR12,34").amount!!, .0001)
    }

    @Test fun currencyBetweenAnAmountAndCreditMarkerCannotEnablePositiveFallback() {
        listOf("-EUR12,34", "12,34EUR-", "12,34 EUR-", "12,34€-", "(EUR12,34)", "(12,34EUR)", "20EUR-").forEach { value ->
            val result = ReceiptFieldsParser.parse("TOTAAL $value\nCARD EUR12,34")
            assertNull(value, result.amount)
            assertTrue(value, result.creditOrRefund)
        }
        // The unlabelled single-currency fallback also rejects the trailing negative format.
        assertNull(ReceiptFieldsParser.parse("Parking 12,34EUR-").amount)
        assertNull(ReceiptFieldsParser.parse("Parking (EUR12,34)").amount)
    }

    @Test fun conflictingTotalsStayUnknownInsteadOfSelectingLargest() {
        val result = ReceiptFieldsParser.parse("TOTAAL EUR 12,34\nTOTAAL EUR 25,00")
        assertNull(result.amount)
        assertTrue(result.amountAmbiguous)
    }

    @Test fun repeatedSameTotalIsOneProposal() {
        val result = ReceiptFieldsParser.parse("TOTAAL 12,34\nTOTAAL EUR 12,34")
        assertEquals(12.34, result.amount!!, .0001)
        assertFalse(result.amountAmbiguous)
    }

    @Test fun unlabelledItemAmountsDatesAndVatAreNotGuessedAsTotal() {
        assertNull(ReceiptFieldsParser.parse("Artikel 2,50\nArtikel 4,50\nBTW 1,47\n04.12.2026\nTel 011 123456").amount)
        assertNull(ReceiptFieldsParser.parse("VAT TOTAL EUR 21,00\nSubtotal EUR 100,00").amount)
        assertNull(ReceiptFieldsParser.parse("No readable price or date").receiptDate)
    }

    @Test fun aSingleUnlabelledCurrencyValueRequiresAWarning() {
        val result = ReceiptFieldsParser.parse("Parking EUR 12,34")
        assertEquals(12.34, result.amount!!, .0001)
        assertTrue(result.usedUnlabelledAmount)
        assertTrue(result.warnings.any { it.contains("Toplam başlığı") })
    }

    @Test fun foreignCurrencyAndRefundAreNotTurnedIntoPositiveEuros() {
        assertNull(ReceiptFieldsParser.parse("TOTAL USD 12.34").amount)
        assertEquals("USD", ReceiptFieldsParser.parse("TOTAL USD 12.34").currency)
        assertNull(ReceiptFieldsParser.parse("TOPLAM 1.200,00 TL").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAL EUR -12,34").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAL € 12,34\nTOTAL GBP 10.00").amount)
    }

    @Test fun negativeTotalCannotFallBackToPositivePaymentAndCreditNotesStayUnknown() {
        listOf("-12,34", "- 12,34", "(12,34)", "12,34-").forEach { total ->
            val result = ReceiptFieldsParser.parse("TOTAAL EUR $total\nCARD EUR 12,34")
            assertNull(total, result.amount)
            assertTrue(total, result.creditOrRefund)
        }
        assertNull(ReceiptFieldsParser.parse("CREDITNOTA\nTOTAAL EUR 12,34").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAAL\n-12,34 EUR\nCARD EUR 12,34").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAAL\n(12,34) EUR\nCARD EUR 12,34").amount)
        assertNull(ReceiptFieldsParser.parse("TOTAAL EUR -12\nCARD EUR 12,00").amount)
    }

    @Test fun taxAndSubtotalValuesOnFollowingLinesAreNotFallbackTotals() {
        assertNull(ReceiptFieldsParser.parse("BTW\nEUR 2,14").amount)
        assertNull(ReceiptFieldsParser.parse("SUB-TOTAL\nEUR 100,00\nVAT\nEUR 21,00").amount)
        assertEquals(121.0, ReceiptFieldsParser.parse("SUBTOTAL\nEUR 100,00\nVAT\nEUR 21,00\nTOTAL\nEUR 121,00").amount!!, .0001)
    }

    @Test fun dateValidationRejectsImpossibleDatesAndAllowsLeapDay() {
        assertNull(ReceiptFieldsParser.parse("DATUM 31.02.2026\nTOTAAL 12,34").receiptDate)
        assertNull(ReceiptFieldsParser.parseDateInput("29.02.2026"))
        assertNull(ReceiptFieldsParser.parseDateInput("04.13.2026"))
        assertEquals(LocalDate.of(2024, 2, 29), ReceiptFieldsParser.parseDateInput("29.02.2024"))
        assertEquals(LocalDate.of(2026, 12, 4), ReceiptFieldsParser.parseDateInput("2026-12-04"))
    }

    @Test fun ambiguousEnglishNumericDatesNeedConfirmation() {
        val result = ReceiptFieldsParser.parse("DATE 03/04/2026\nTOTAL EUR 12.34")
        assertNull(result.receiptDate)
        assertTrue(result.dateAmbiguous)
        assertEquals(LocalDate.of(2026, 4, 3), ReceiptFieldsParser.parse("DATUM 03/04/2026").receiptDate)
    }

    @Test fun expiryDateIsExcludedButMultipleTransactionDatesAreAmbiguous() {
        val result = ReceiptFieldsParser.parse("DATUM 04.12.2026\nVALID UNTIL 31.12.2026")
        assertEquals(LocalDate.of(2026, 12, 4), result.receiptDate)
        val ambiguous = ReceiptFieldsParser.parse("DATUM 04.12.2026\nDATUM 05.12.2026")
        assertNull(ambiguous.receiptDate)
        assertTrue(ambiguous.dateAmbiguous)
    }

    @Test fun documentDateDoesNotMoveExpenseAndIsoWeekBoundaryIsHandled() {
        val monday = LocalDate.of(2026, 12, 28)
        assertNull(receiptDateMismatchMessage(monday, monday))
        assertTrue(receiptDateMismatchMessage(LocalDate.of(2027, 1, 1), monday)!!.contains("seçili günden farklı"))
        assertTrue(receiptDateMismatchMessage(LocalDate.of(2027, 1, 4), monday)!!.contains("haftanın dışında"))
    }
}
