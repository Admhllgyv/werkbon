package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class ProformaWorkflowTest {
    private val projectLabel = "G26001 - Antwerpen"
    private val customer = Customer("GÖZEN", "Voorbeeldstraat", "12", "3500", "Hasselt", "BE", "BE0123456789", 32.0, proformaRequired = false)
    private val record = Proforma("record-1", projectLabel, "04/12/2026", listOf(ProformaItem("Uren", 8.0, 32.0)), year = 2026, week = 48, subtotal = 256.0)
    private val invoice = SentInvoice("2026W48-01-001", "04/12/2026", customer.name, projectLabel, 256.0,
        workYear = 2026, workWeek = 48, workProjectCode = "G26001", workCustomerVat = "BE0123456789")
    private fun state() = Store.defaults().copy(customers = listOf(customer), projects = listOf(Project("G26001", "Antwerpen", customer.name)), proformas = listOf(record), sentInvoices = emptyList())

    @Test fun directInvoiceCustomersHaveNoPendingApprovalAndExistingInvoiceStatusWins() {
        val state = state()
        assertFalse(requiresProforma(state, record))
        assertEquals("Çalışma dökümü", proformaStatusLabel(state, record))
        assertEquals("Çalışma dökümü", proformaDocumentLabel(state, record))
        assertEquals("Faturalandı", proformaStatusLabel(state, record.copy(invoiceNumber = invoice.invoiceNumber)))
        val unknown = state.copy(projects = emptyList())
        assertTrue(requiresProforma(unknown, record))
        assertEquals("Müşteri kontrolü gerekli", proformaStatusLabel(unknown, record))
        val required=state.copy(customers=listOf(customer.copy(proformaRequired=true)))
        assertEquals("Hazır taslak",proformaStatusLabel(required,record))
        assertEquals("PDF dışa aktarıldı",proformaStatusLabel(required,record.copy(exported=true)))
        assertEquals("Referans kayıtlı",proformaStatusLabel(required,record.copy(reference="TEST-ORDER")))
    }

    @Test fun directInvoiceLinksOneMatchingRecordWithoutInventingAnApprovalReference() {
        val state = state().copy(sentInvoices = listOf(invoice))
        val result = linkInvoicedProforma(state, invoice, 256.0)
        assertEquals(invoice.invoiceNumber, result.proformas.single().invoiceNumber)
        assertEquals("", result.proformas.single().reference)
        assertEquals(state.sentInvoices, result.sentInvoices)
        assertEquals(state.customers, result.customers)
    }

    @Test fun linkingRequiresConfirmedInvoiceUniqueMatchAndSameVat() {
        assertEquals(state(), linkInvoicedProforma(state(), invoice, 256.0))
        val duplicated = state().copy(sentInvoices = listOf(invoice), proformas = listOf(record, record.copy(id = "record-2")))
        assertEquals(duplicated, linkInvoicedProforma(duplicated, invoice, 256.0))
        val wrongVat = invoice.copy(workCustomerVat = "NL857297582B02")
        val stateWithWrongVat = state().copy(sentInvoices = listOf(wrongVat))
        assertEquals(stateWithWrongVat, linkInvoicedProforma(stateWithWrongVat, wrongVat, 256.0))
        val wrongAmount = state().copy(sentInvoices = listOf(invoice))
        assertEquals(wrongAmount, linkInvoicedProforma(wrongAmount, invoice, 255.0))
    }

    @Test fun existingInvoiceLinksAndReferenceConflictsAreNotOverwritten() {
        val invoiced = record.copy(invoiceNumber = "older-invoice")
        val state = state().copy(sentInvoices = listOf(invoice), proformas = listOf(invoiced))
        assertEquals(state, linkInvoicedProforma(state, invoice, 256.0))
        val approved = record.copy(reference = "BE261825 / G26001")
        val conflict = state().copy(sentInvoices = listOf(invoice), proformas = listOf(approved))
        assertEquals(conflict, linkInvoicedProforma(conflict, invoice, 256.0))
    }
    @Test fun newStatementKeepsItsCreationModeWhenCustomerPreferenceChanges() {
        val statement = record.copy(approvalRequired = false)
        val changedCustomer = state().copy(customers = listOf(customer.copy(proformaRequired = true)))
        assertFalse(requiresProforma(changedCustomer, statement))
        assertEquals("Çalışma dökümü", proformaStatusLabel(changedCustomer, statement))
        assertEquals("Çalışma dökümü", proformaDocumentLabel(changedCustomer, statement))
        assertTrue(requiresProforma(changedCustomer, record))
    }

    @Test fun duplicateProjectCodesAndMissingCustomerLinksDoNotAutoAssociateInvoices() {
        val otherCustomer = customer.copy(name = "GÖZEN NL", btw = "NL857297582B02")
        val ambiguous = state().copy(customers = listOf(customer, otherCustomer),
            projects = listOf(Project("G26001", "Antwerpen", customer.name), Project("G26001", "Amsterdam", otherCustomer.name)),
            sentInvoices = listOf(invoice))
        assertEquals(ambiguous, linkInvoicedProforma(ambiguous, invoice, 256.0))
        val missingCustomer = state().copy(customers = emptyList(), sentInvoices = listOf(invoice))
        assertEquals(missingCustomer, linkInvoicedProforma(missingCustomer, invoice, 256.0))
    }

    @Test fun changingProjectCustomerVatCannotReuseOrInvoiceAnotherVatSnapshot() {
        val beRecord = record.copy(customerVat = "BE0123456789", approvalRequired = false)
        val nlCustomer = customer.copy(btw = "NL857297582B02")
        val nlInvoice = invoice.copy(workCustomerVat = "NL857297582B02")
        val changed = state().copy(customers = listOf(nlCustomer), proformas = listOf(beRecord), sentInvoices = listOf(nlInvoice))
        assertFalse(proformaMatchesCustomer(beRecord, nlCustomer))
        assertEquals(changed, linkInvoicedProforma(changed, nlInvoice, 256.0))
        val nlRecord = record.copy(id = "nl-record", customerVat = "NL857297582B02", approvalRequired = false)
        val both = changed.copy(proformas = listOf(beRecord, nlRecord))
        val linked = linkInvoicedProforma(both, nlInvoice, 256.0)
        assertEquals("", linked.proformas.first().invoiceNumber)
        assertEquals(nlInvoice.invoiceNumber, linked.proformas.last().invoiceNumber)
    }

}
