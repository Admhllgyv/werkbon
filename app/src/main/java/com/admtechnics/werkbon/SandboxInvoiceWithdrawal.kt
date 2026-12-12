package com.admtechnics.werkbon

/** Release one original sandbox invoice only after Billit confirms its absence. */
internal object SandboxInvoiceWithdrawal {
    fun available(state:AppState,invoice:SentInvoice):Boolean =
        !state.isReleasedSandboxInvoice(invoice)&&!invoice.sandboxReplacement&&canVerify(state,invoice)

    fun canVerify(state:AppState,invoice:SentInvoice):Boolean =
        invoice.environment==InvoiceEnvironment.SANDBOX&&
            invoice.billitOrderId>0&&invoice.billitExternalKey.isNotBlank()&&invoice.workYear>0&&invoice.workWeek in 1..53&&
            invoice.workProjectCode.isNotBlank()&&invoice.workCustomerVat.isNotBlank()&&
            state.sentInvoices.singleOrNull{it.invoiceNumber.equals(invoice.invoiceNumber,true)}==invoice

    fun verifyAbsent(connection:BillitLiveConnection,state:AppState,invoice:SentInvoice,
        get:(BillitLiveConnection,String,InvoiceEnvironment)->org.json.JSONObject=BillitLiveReadOnly::get
    ){
        require(available(state,invoice)){"Sandbox fatura kimliği doğrulanamadı."}
        check(isAbsent(connection,state,invoice,get)){"Fatura hâlâ Billit Sandbox'ta görünüyor. Önce oradan kaldırın."}
    }

    fun isAbsent(connection:BillitLiveConnection,state:AppState,invoice:SentInvoice,
        get:(BillitLiveConnection,String,InvoiceEnvironment)->org.json.JSONObject=BillitLiveReadOnly::get
    ):Boolean {
        require(canVerify(state,invoice)){"Sandbox fatura kimliği doğrulanamadı."}
        require(invoice.billitExternalKey==PendingBillitInvoice.key(invoice,connection.partyId)){
            "Faturanın oluşturulduğu sandbox hesabını bağlayın."
        }
        for((field,value) in listOf("OrderNumber" to invoice.invoiceNumber,"ExternalProviderID" to invoice.billitExternalKey)){
            val found=BillitLiveReadOnly.orders(get(connection,BillitLiveReadOnly.filterPath(field,value),
                InvoiceEnvironment.SANDBOX),field,value)
            if(found.isNotEmpty())return false
        }
        return true
    }

    fun release(state:AppState,invoice:SentInvoice):AppState {
        require(available(state,invoice)){"Bu sandbox kaydı değişti veya daha önce açıldı."}
        return state.copy(releasedSandboxInvoices=state.releasedSandboxInvoices+invoice.invoiceNumber)
    }
}

internal fun AppState.isReleasedSandboxInvoice(invoice:SentInvoice):Boolean =
    invoice.environment==InvoiceEnvironment.SANDBOX&&invoice.invoiceNumber.isNotBlank()&&invoice.invoiceNumber in releasedSandboxInvoices

internal fun AppState.isClearedLegacyTestInvoice(invoice:SentInvoice):Boolean =
    invoice.environment==InvoiceEnvironment.UNKNOWN&&invoice.invoiceNumber in clearedLegacyTestInvoices

internal val AppState.billingInvoices get()=sentInvoices.filterNot{isReleasedSandboxInvoice(it)||isClearedLegacyTestInvoice(it)}
internal fun AppState.invoiceSendHistory(environment:InvoiceEnvironment):List<SentInvoice> =
    if(environment==InvoiceEnvironment.PRODUCTION)sentInvoices.filterNot{isReleasedSandboxInvoice(it)} else billingInvoices
internal fun AppState.isReleasedSandboxProforma(record:Proforma):Boolean =
    record.invoiceNumber.isNotBlank()&&sentInvoices.any{
        it.invoiceNumber==record.invoiceNumber&&(isReleasedSandboxInvoice(it)||isClearedLegacyTestInvoice(it))
    }
internal val AppState.billingProformas get()=proformas.filterNot{isReleasedSandboxProforma(it)||it.id in supersededProformaIds}

internal fun AppState.isClearedSandboxInvoice(invoice:SentInvoice):Boolean =
    isReleasedSandboxInvoice(invoice)&&invoice.invoiceNumber in clearedSandboxInvoices||isClearedLegacyTestInvoice(invoice)

internal fun AppState.isClearedSandboxProforma(record:Proforma):Boolean =
    sentInvoices.any{
        it.invoiceNumber==record.invoiceNumber&&isClearedSandboxInvoice(it)
    }
