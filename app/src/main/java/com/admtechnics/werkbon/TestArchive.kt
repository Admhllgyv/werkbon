package com.admtechnics.werkbon

/** Only newly acknowledged sandbox submissions have proven sandbox provenance.
 * Older records stay UNKNOWN until the user individually verifies they were tests.
 * An archive flag never changes the original amount, identifier, or approval linkage. */
enum class InvoiceEnvironment { UNKNOWN, SANDBOX, PRODUCTION }

internal val AppState.visibleInvoices: List<SentInvoice> get() = billingInvoices.filterNot { it.testArchived || it.localHidden }
internal val AppState.visibleProformas: List<Proforma> get() = billingProformas.filterNot { it.testArchived }

internal fun invoiceEnvironmentLabel(environment: InvoiceEnvironment): String = when(environment) {
    InvoiceEnvironment.SANDBOX -> "Sandbox · test ortamı"
    InvoiceEnvironment.PRODUCTION -> "Canlı ortam"
    InvoiceEnvironment.UNKNOWN -> "Eski kayıt · ortam bilinmiyor"
}

private fun sameNumber(a:String,b:String):Boolean=a.trim().equals(b.trim(),true)

/** Pure, all-or-nothing selection validation. Keep the entire ledger and every PDF.
 * All duplicate checks, sequence calculations, historical work locks and references
 * must continue to use sentInvoices/proformas, never only the visible subset. */
internal fun changeTestArchive(
    state:AppState, invoiceNumbers:Set<String>, proformaIds:Set<String>,
    archive:Boolean, verified:Boolean=false
):AppState {
    require(invoiceNumbers.isNotEmpty()||proformaIds.isNotEmpty()) { "Önce kayıt seçin." }
    require(!archive||verified) { "Kayıtların yalnızca test olduğunu doğrulayın." }
    val invoices=invoiceNumbers.map { number ->
        require(number.isNotBlank()) { "Fatura numarası eksik." }
        val row=state.sentInvoices.singleOrNull { sameNumber(it.invoiceNumber,number) }
            ?: throw IllegalArgumentException("Fatura kimliği bulunamadı veya birden fazla kayıtla eşleşiyor.")
        require(row.invoiceNumber==number&&row.testArchived!=archive) { "Fatura durumu değişti. Listeyi yeniden açın." }
        require(!archive||row.environment!=InvoiceEnvironment.PRODUCTION) { "Canlı faturalar test arşivine alınamaz." }
        row
    }
    val documents=proformaIds.map { id ->
        require(id.isNotBlank()) { "Belge kimliği eksik." }
        val row=state.proformas.singleOrNull { it.id==id }
            ?: throw IllegalArgumentException("Belge kimliği bulunamadı veya birden fazla kayıtla eşleşiyor.")
        require(row.testArchived!=archive) { "Belge durumu değişti. Listeyi yeniden açın." }
        if(archive&&row.invoiceNumber.isNotBlank()) {
            val linked=state.sentInvoices.singleOrNull { sameNumber(it.invoiceNumber,row.invoiceNumber) }
                ?: throw IllegalArgumentException("Bağlı fatura bulunamadı veya belirsiz. Bu belge korunuyor.")
            require(linked.environment!=InvoiceEnvironment.PRODUCTION&&(linked.testArchived||linked in invoices)) {
                "Bağlı fatura test arşivinde değil. Faturayı da doğrulayıp birlikte seçin."
            }
        }
        row
    }
    return state.copy(
        sentInvoices=state.sentInvoices.map { if(it in invoices) it.copy(testArchived=archive) else it },
        proformas=state.proformas.map { if(it in documents) it.copy(testArchived=archive) else it }
    )
}

/** Hide only PDF snapshots explicitly linked to an archived test record, not Werkbons
 * or unlinked historical previews. The append-only document index is unchanged. */
internal fun visibleProjectDocuments(state:AppState,documents:List<GeneratedDocument>):List<GeneratedDocument> {
    val archived=state.proformas.filter { (it.testArchived||state.isClearedSandboxProforma(it))&&it.id.isNotBlank()&&state.proformas.count { p->p.id==it.id }==1 }.map{it.id}.toSet()
    val current = state.proformas.groupBy { it.id }
    return documents.filter { document ->
        if (document.type == DocumentType.WERKBON || document.recordId.isBlank()) true
        else {
            val record = current[document.recordId]?.singleOrNull()
            record != null && record.id !in archived && (record.pdfId.isBlank() || record.pdfId == document.id)
        }
    }
}
