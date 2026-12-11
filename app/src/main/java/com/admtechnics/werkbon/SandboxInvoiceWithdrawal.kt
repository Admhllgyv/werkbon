package com.admtechnics.werkbon

/** A single local release, after the exact sandbox document has been removed in Billit. */
internal object SandboxInvoiceWithdrawal {
    fun available(state:AppState,invoice:SentInvoice):Boolean =
        state.releasedSandboxInvoice.isEmpty()&&invoice.environment==InvoiceEnvironment.SANDBOX&&
            invoice.billitOrderId>0&&invoice.billitExternalKey.isNotBlank()&&invoice.workYear>0&&invoice.workWeek in 1..53&&
            invoice.workProjectCode.isNotBlank()&&invoice.workCustomerVat.isNotBlank()&&
            state.sentInvoices.singleOrNull{it.invoiceNumber.equals(invoice.invoiceNumber,true)}==invoice

    fun verifyAbsent(connection:BillitLiveConnection,state:AppState,invoice:SentInvoice,
        get:(BillitLiveConnection,String,InvoiceEnvironment)->org.json.JSONObject=BillitLiveReadOnly::get
    ){
        require(available(state,invoice)){"Sandbox fatura kimliği doğrulanamadı."}
        require(invoice.billitExternalKey==PendingBillitInvoice.key(invoice,connection.partyId)){
            "Faturanın oluşturulduğu sandbox hesabını bağlayın."
        }
        for((field,value) in listOf("OrderNumber" to invoice.invoiceNumber,"ExternalProviderID" to invoice.billitExternalKey)){
            val found=BillitLiveReadOnly.orders(get(connection,BillitLiveReadOnly.filterPath(field,value),
                InvoiceEnvironment.SANDBOX),field,value)
            check(found.isEmpty()){"Fatura hâlâ Billit Sandbox'ta görünüyor. Önce oradan kaldırın."}
        }
    }

    fun release(state:AppState,invoice:SentInvoice):AppState {
        require(available(state,invoice)){"Fatura değişti veya tek seferlik işlem kullanıldı."}
        return state.copy(releasedSandboxInvoice=invoice.invoiceNumber)
    }
}

internal fun AppState.isReleasedSandboxInvoice(invoice:SentInvoice):Boolean =
    invoice.environment==InvoiceEnvironment.SANDBOX&&invoice.invoiceNumber.isNotBlank()&&invoice.invoiceNumber==releasedSandboxInvoice

internal val AppState.billingInvoices get()=sentInvoices.filterNot{isReleasedSandboxInvoice(it)}
internal fun AppState.isReleasedSandboxProforma(record:Proforma):Boolean =
    releasedSandboxInvoice.isNotBlank()&&record.invoiceNumber==releasedSandboxInvoice&&sentInvoices.any{isReleasedSandboxInvoice(it)}
internal val AppState.billingProformas get()=proformas.filterNot{isReleasedSandboxProforma(it)}
