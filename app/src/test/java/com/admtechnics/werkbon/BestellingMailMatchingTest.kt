package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class BestellingMailMatchingTest {
    private val project=Project("E260315","Synthetic site","Synthetic BE")
    private val customer=Customer("Synthetic BE",btw="BE0123456789",workflow=CustomerWorkflow(bestellingRequired=true,bestellingMailTracking=true))
    private val record=Proforma("p1",TeamProjectKeys.label(project),"01/12/2026",emptyList(),year=2026,week=48,subtotal=4170.84,customerVat="BE0123456789")
    private val source=BestellingMailSource("synthetic","1","Bestelling.pdf","2026-12-07T08:00:00Z","orders@example.test",listOf(customer.name),"Synthetic",500)
    private val order=Bestelling("BE261825","E260315",48,4170.84)
    private fun state()=Store.defaults().copy(customers=listOf(customer),projects=listOf(project),proformas=listOf(record),sentInvoices=emptyList())
    private fun candidate(o:Bestelling=order)=BestellingMailCandidate(source,o)
    @Test fun explicitYearAndUniqueInferredYearAreDistinct(){
        val text="Bestellingsnr: BE261825 / E260315\nWerk week 48\nTotaalbedrag: € 4.170,84"
        assertNull(BestellingReader.parse(text).year)
        assertEquals(2026,BestellingReader.parse(text.replace("week 48","week 48 / 2026")).year)
        assertEquals(record,BestellingMailMatching.match(state(),candidate()).proforma)
        assertNull(BestellingMailMatching.match(state(),candidate(order.copy(year=2025))).proforma)
        val two=state().copy(proformas=listOf(record,record.copy(id="p2",year=2025)))
        assertNull(BestellingMailMatching.match(two,candidate()).proforma)
        assertEquals(record,BestellingMailMatching.match(two,candidate(order.copy(year=2026))).proforma)
        assertThrows(IllegalStateException::class.java){BestellingReader.parse(text+"\nBestellingsnr: BE261826 / E260315")}
    }
    @Test fun exactCustomerVatAmountAndPolicyAreRequired(){
        assertFalse(BestellingMailMatching.match(state().copy(proformas=listOf(record.copy(customerVat=""))),candidate()).ready)
        assertFalse(BestellingMailMatching.match(state().copy(proformas=listOf(record.copy(customerVat="NL123456789B01"))),candidate()).ready)
        assertFalse(BestellingMailMatching.match(state().copy(customers=listOf(customer.copy(workflow=CustomerWorkflow()))),candidate()).ready)
        assertFalse(BestellingMailMatching.match(state(),candidate(order.copy(amount=4170.85))).ready)
        assertFalse(BestellingMailMatching.match(state(),candidate().copy(source=source.copy(customerNames=listOf("Synthetic NL")))).ready)
        assertFalse(BestellingMailMatching.match(state().copy(projects=listOf(project,project.copy(name="Other",customerName="Synthetic NL"))),candidate()).ready)
    }
    @Test fun incompleteAndBusyScansCannotOfferAutomaticReview(){
        val bytes=ByteArray(source.size){1}
        val c=candidate().copy(pdfSha256=BestellingInbox.digest(bytes))
        val full=BestellingInbox.Snapshot(configured=true,candidates=listOf(c))
        assertTrue(BestellingInbox.reviewMatches(state(),full).single().ready)
        assertFalse(BestellingInbox.reviewMatches(state(),full.copy(truncated=true)).single().ready)
        assertFalse(BestellingInbox.reviewMatches(state(),full.copy(busy=true)).single().ready)
        assertFalse(BestellingInbox.reviewMatches(state(),full.copy(candidates=listOf(candidate()))).single().ready)
        BestellingInbox.requireSamePdf(c,bytes)
        assertThrows(IllegalStateException::class.java){BestellingInbox.requireSamePdf(c,ByteArray(source.size){2})}
        assertThrows(IllegalStateException::class.java){BestellingInbox.requireSamePdf(c,ByteArray(source.size-1))}
    }
    @Test fun unreadableAttachmentBlocksOnlyItsPossibleCustomerScope(){
        val valid=candidate().copy(pdfSha256="a".repeat(64))
        val bad=BestellingMailCandidate(source.copy(messageId="broken"),null,"Broken PDF")
        val unrelated=bad.copy(source=bad.source.copy(customerNames=listOf("Other synthetic customer")))
        val snapshot=BestellingInbox.Snapshot(configured=true,candidates=listOf(valid,bad))
        assertTrue(BestellingInbox.reviewMatches(state(),snapshot).none{it.ready})
        assertEquals(1,BestellingInbox.reviewMatches(state(),snapshot.copy(candidates=listOf(valid,unrelated))).count{it.ready})
    }
    @Test fun distinctFileContentsWithIdenticalParsedOrderAreNotSilentDuplicates(){
        val first=candidate().copy(pdfSha256="a".repeat(64))
        val second=first.copy(source=source.copy(messageId="second"),pdfSha256="b".repeat(64))
        assertTrue(BestellingMailMatching.matches(state(),listOf(first,second)).none{it.ready})
        val identical=second.copy(pdfSha256=first.pdfSha256)
        assertEquals(1,BestellingMailMatching.matches(state(),listOf(first,identical)).count{it.ready})
    }
    @Test fun conflictingDocumentsAndUsedOrdersCannotBeSelected(){
        val other=candidate(order.copy(order="BE261826")).copy(source=source.copy(messageId="second"))
        assertTrue(BestellingMailMatching.matches(state(),listOf(candidate(),other)).none{it.ready})
        val repeated=candidate().copy(source=source.copy(messageId="repeat"))
        assertEquals(1,BestellingMailMatching.matches(state(),listOf(candidate(),repeated)).count{it.ready})
        val used=state().copy(sentInvoices=listOf(SentInvoice("old","2026-12-01",customer.name,record.projectName,4170.84,order.reference)))
        assertFalse(BestellingMailMatching.match(used,candidate()).ready)
        assertFalse(BestellingMailMatching.match(state().copy(proformas=listOf(record.copy(testArchived=true))),candidate()).ready)
    }
}
