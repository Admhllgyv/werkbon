package com.admtechnics.werkbon

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ReceiptOcrEvidenceTest {
    private fun bank(detail:String="DEBITMASTERCARD-BETALING",extra:String="",amount:String="€ -18,37")=
        "SYNTHETIC STORE\n9 december 2026\n$amount\nBedrag splitsen\nIk herken deze verrichting niet\nDetails van de verrichting\n$detail\n$extra"

    @Test fun aSecondReadingFindsActualPurchaseDateInsteadOfPostingDate(){
        val first=bank()
        val second=bank("DEBIT MASTERCARD – BETALING VIA GooglePay 07 ⁄ 12","SYNTHETIC STORE 18,37 EUR KAART NR 0000")
        assertTrue(ReceiptOcrEvidence.needsMore(ReceiptFieldsParser.parse(first)))
        val result=ReceiptOcrEvidence.resolve(listOf(first,second))
        assertEquals(18.37,result.amount!!,.001)
        assertEquals(LocalDate.of(2026,12,7),result.receiptDate)
        assertEquals(LocalDate.of(2026,12,9),result.bankBookingDate)
        assertTrue(result.bankPurchaseDateExplicit)
        assertFalse(result.dateAmbiguous)
        assertEquals(result,ReceiptOcrEvidence.resolve(listOf(result.rawText)+result.alternativeTexts))
    }

    @Test fun aMissingFieldMayBeRecoveredButConflictingReadingsNeverChooseAnAmountOrDate(){
        val first="DATUM 04.12.2026\nTOTAAL"
        val second="TOTAAL EUR 12,34"
        val result=ReceiptOcrEvidence.resolve(listOf(first,second))
        assertEquals(12.34,result.amount!!,.001)
        assertEquals(LocalDate.of(2026,12,4),result.receiptDate)
        val conflict=ReceiptOcrEvidence.resolve(listOf("DATUM 04.12.2026\nTOTAAL EUR 12,34","DATUM 05.12.2026\nTOTAAL EUR 13,34"))
        assertNull(conflict.amount);assertNull(conflict.receiptDate)
        assertTrue(conflict.amountAmbiguous);assertTrue(conflict.dateAmbiguous)
        val purchaseConflict=ReceiptOcrEvidence.resolve(listOf(bank("DEBITMASTERCARD-BETALING 07/12"),bank("DEBITMASTERCARD-BETALING 08/12")))
        assertNull(purchaseConflict.receiptDate)
        assertTrue(purchaseConflict.dateAmbiguous)
    }

    @Test fun aPassCannotOverrideRefundForeignCurrencyIncomingTransferOrPendingEvidence(){
        val valid=bank("DEBITMASTERCARD-BETALING 07/12")
        for(extra in listOf("REFUND","USD 18,37","OVERSCHRIJVING","ONTVANGEN")){
            assertNull(extra,ReceiptOcrEvidence.resolve(listOf(valid,bank(extra=extra))).amount)
        }
        assertNull(ReceiptOcrEvidence.resolve(listOf(valid,bank(amount="€ +18,37"))).amount)
        assertTrue(ReceiptOcrEvidence.resolve(listOf(valid,bank(extra="In behandeling"))).bankPending)
        assertNull(ReceiptOcrEvidence.resolve(listOf("Bedrag splitsen\nTOTAAL EUR 18,37")).amount)
    }

    @Test fun spatialReadingJoinsOnlyAlignedNonOverlappingLinesInReadingOrder(){
        fun line(text:String,l:Int,t:Int,r:Int,b:Int)=ReceiptOcrEvidence.Line(text,l,t,r,b)
        assertEquals("DATUM 04.12.2026\nTOTAAL EUR 12,34",
            ReceiptOcrEvidence.spatialText(listOf(line("EUR 12,34",120,50,195,66),line("DATUM",5,5,60,21),
                line("TOTAAL",5,49,60,65),line("04.12.2026",120,6,195,22))))
    }
}
