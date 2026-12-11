package com.admtechnics.werkbon

import kotlin.math.abs
import android.content.Context
import java.io.File

fun requiresProforma(state: AppState, record: Proforma): Boolean = record.approvalRequired ?: customerRequiresProforma(state, record.projectName)

fun proformaStatusLabel(state: AppState, record: Proforma): String = when {
    record.invoiceNumber.isNotBlank() -> "Faturalandı"
    !requiresProforma(state, record) -> "Çalışma dökümü"
    record.reference.isNotBlank() -> "Referans kayıtlı"
    record.exported -> "PDF dışa aktarıldı"
    customerForProject(state,record.projectName)==null -> "Müşteri kontrolü gerekli"
    else -> "Hazır taslak"
}

fun proformaDocumentLabel(state: AppState, record: Proforma): String =
    if (requiresProforma(state, record)) "Proforma" else "Çalışma dökümü"

fun documentTypeLabel(type: DocumentType): String = when (type) {
    DocumentType.WERKBON -> "Werkbon"
    DocumentType.PROFORMA -> "Proforma"
    DocumentType.WORK_STATEMENT -> "Çalışma dökümü"
}

/** Legacy records have no VAT snapshot; never invent one during migration. */
fun proformaMatchesCustomer(record: Proforma, customer: Customer?): Boolean {
    if (customer == null) return false
    if (record.customerVat.isBlank()) return true
    val recordedVat = record.customerVat.filter { it.isLetterOrDigit() }.uppercase()
    val currentVat = customer.btw.filter { it.isLetterOrDigit() }.uppercase()
    return recordedVat.isNotBlank() && recordedVat == currentVat
}

/** Match a unique current project; never fall back to a partial project or customer name. */
fun matchingInvoiceProformas(
    state: AppState,
    projectLabel: String,
    year: Int,
    week: Int,
    subtotal: Double,
    reference: String
): List<Proforma> {
    if (!subtotal.isFinite() || subtotal <= 0) return emptyList()
    val selectedProject = resolveProject(state, projectLabel) ?: return emptyList()
    if (state.projects.count { it.code.trim().equals(selectedProject.code.trim(), true) } != 1) return emptyList()
    val selectedCustomer = customerForProject(state, projectLabel) ?: return emptyList()
    return state.billingProformas.filter { record ->
        val project = resolveProject(state, record.projectName)
        val customer = customerForProject(state, record.projectName)
        !record.testArchived && project == selectedProject && customer == selectedCustomer && proformaMatchesCustomer(record, selectedCustomer) && record.year == year && record.week == week &&
            abs(record.subtotal - subtotal) < .005 && record.invoiceNumber.isBlank() &&
            (record.reference.isBlank() || record.reference.trim().equals(reference.trim(), true))
    }
}

/** Link only a confirmed, persisted invoice to one unambiguous work record; approval is not invented. */
fun linkInvoicedProforma(state: AppState, invoice: SentInvoice, subtotal: Double): AppState {
    if (invoice.testArchived || invoice.invoiceNumber.isBlank() || state.sentInvoices.none { it == invoice }) return state
    val project = resolveProject(state, invoice.projectName) ?: return state
    if (!invoice.workProjectCode.equals(project.code, true)) return state
    val customer = customerForProject(state, invoice.projectName) ?: return state
    val vat = customer.btw.filter { it.isLetterOrDigit() }.uppercase()
    if (invoice.workCustomerVat.isBlank() || invoice.workCustomerVat != vat) return state
    val record = matchingInvoiceProformas(state, invoice.projectName, invoice.workYear, invoice.workWeek, subtotal, invoice.reference).singleOrNull() ?: return state
    return state.copy(proformas = state.proformas.map {
        if (it.id == record.id) it.copy(invoiceNumber = invoice.invoiceNumber, reference = invoice.reference.trim().ifBlank { it.reference }) else it
    })
}

/** Opens an actually saved original. A later regenerated preview never impersonates that original. */
fun originalProformaPdf(ctx: Context, record: Proforma): File? {
    if(record.autoSource.isNotBlank()&&record.pdfId.isBlank())return null
    val safeId = record.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
    if (safeId != record.id || safeId.isBlank()) return null
    // A work report is a different document type even if a legacy record ID collides.
    // Keep ambiguity protection for multiple genuine proforma/statement originals.
    val associated = DocumentStore.load(ctx).filter {
        it.recordId == record.id && it.type in setOf(DocumentType.PROFORMA, DocumentType.WORK_STATEMENT)
    }
    if (record.pdfId.isNotBlank()) return associated.singleOrNull { it.id == record.pdfId }
        ?.let { DocumentStore.file(ctx, it) }
    if (associated.size > 1) return null
    val generated = associated.singleOrNull()
    generated?.let { DocumentStore.file(ctx, it) }?.let { return it }
    val legacy = DataFiles.resolve(ctx, "proforma_pdfs/Proforma_${safeId}.pdf")
    return legacy.takeIf { DocumentStore.matchesOriginal(it, generated?.sha256.orEmpty()) }
}


internal fun Proforma.canEditLocally(): Boolean =
    !testArchived && !exported && invoiceNumber.isBlank() && reference.isBlank()
