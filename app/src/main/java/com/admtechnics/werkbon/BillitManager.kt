package com.admtechnics.werkbon

import android.content.Context
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

object BillitManager {

    fun duplicateWork(state: AppState, projectLabel: String, year: Int, week: Int,
                      environment: InvoiceEnvironment = InvoiceEnvironment.SANDBOX): SentInvoice? {
        val project = resolveProject(state,projectLabel) ?: return null
        val customer = customerForProject(state,projectLabel)
        val vat = customer?.let(WeeklyFinance::vatId)
        return state.invoiceSendHistory(environment).firstOrNull { inv ->
            if(inv.workCustomerVat.isNotBlank()&&vat!=null&&!inv.workCustomerVat.equals(vat,true))return@firstOrNull false
            val period = Regex("^(\\d{4})W(\\d{1,2})-").find(inv.invoiceNumber)
            val oldYear = if (inv.workYear > 0) inv.workYear else period?.groupValues?.get(1)?.toIntOrNull()
            val oldWeek = if (inv.workWeek > 0) inv.workWeek else period?.groupValues?.get(2)?.toIntOrNull()
            val recorded=resolveProject(state,inv.projectName)
            val sameCustomer=if(inv.workCustomerVat.isNotBlank())inv.workCustomerVat.equals(vat,true)
                else inv.customerName.trim().equals(customer?.name?.trim(),true)
            oldYear==year&&oldWeek==week&&(recorded==project||
                (recorded==null&&sameCustomer&&(state.projectsForCode(inv.workProjectCode).singleOrNull()==project||
                    project.identities().any{it.label().trim().equals(inv.projectName.trim(),true)})))
        }
    }

    fun sendInvoice(
        ctx: Context,
        state: AppState,
        projectLabel: String,
        invoiceNumber: String,
        totalAmount: Double,
        btwRate: Double,
        subtotalAmount: Double,
        reference: String = "",
        description: String = "",
        reverseCharge: Boolean = false,
        onFinished: () -> Unit = {},
        expectedWorkRevision: Long? = null,
        environment: InvoiceEnvironment = InvoiceEnvironment.SANDBOX,
        approvedProduction: Boolean = false,
        approvedPartyId: String = "",
        selectedWorkYear: Int? = null,
        selectedWorkWeek: Int? = null,
        expectedExpenses: List<Expense>? = null,
        bestelling: Bestelling? = null,
        beforeReserve: (suspend () -> Unit)? = null,
        onSuccess: (AppState) -> Unit
    ) {
        if (environment==InvoiceEnvironment.SANDBOX&&(state.billitApiKey.isBlank()||state.billitPartyId.isBlank())) {
            Toast.makeText(ctx, "Lütfen Ayarlar'dan Billit API ve Party ID bilgilerini girin.", Toast.LENGTH_LONG).show()
            onFinished()
            return
        }

        val proj = resolveProject(state,projectLabel)
        val matches = state.customers.filter { it.name.trim().equals(proj?.customerName?.trim(), ignoreCase = true) }
        val customer = matches.singleOrNull()
        if (customer == null) {
            Toast.makeText(ctx, "Projenin müşteri bağlantısı eksik veya belirsiz. Projeler ekranından doğru firmayı seçip kaydedin.", Toast.LENGTH_LONG).show()
            onFinished()
            return
        }
        if (listOf(customer.name, customer.btw, customer.street, customer.houseNumber, customer.zipCode, customer.city, customer.country).any { it.isBlank() }) {
            Toast.makeText(ctx, "Müşteri adresi veya BTW numarası eksik. Ayarlar ekranını kontrol edin.", Toast.LENGTH_LONG).show()
            onFinished()
            return
        }
        val period = Regex("^(\\d{4})W(\\d{1,2})-").find(invoiceNumber)
        val workYear = selectedWorkYear ?: period?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val workWeek = selectedWorkWeek ?: period?.groupValues?.get(2)?.toIntOrNull() ?: 0
        if (customer.workflow.bestellingRequired &&
            (proj==null||bestelling?.matchesInvoice(state,proj,workYear,workWeek,subtotalAmount,reference)!=true)) {
            Toast.makeText(ctx, "Doğrulanmış Bestelling referansı olmadan fatura oluşturulamaz.", Toast.LENGTH_LONG).show()
            onFinished()
            return
        }
        val invoiceReference=bestelling?.reference?:reference.trim()
        if (duplicateWork(state, projectLabel, workYear, workWeek, environment) != null) {
            Toast.makeText(ctx, "Bu çalışma daha önce faturalanmış.", Toast.LENGTH_LONG).show()
            onFinished()
            return
        }
        try { TeamCorrectionSync.beginInvoice(ctx,expectedWorkRevision) }
        catch(e:Exception) {
            Toast.makeText(ctx,e.message?:"Saat düzeltmesi devam ediyor.",Toast.LENGTH_LONG).show()
            onFinished();return
        }
        // The entire financial intent is durable before any remote write. Only one
        // new invoice can be reserved; completion is persisted on the main thread.
        CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate).launch {
            try {
                val invoice=SentInvoice(invoiceNumber,
                    java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",java.util.Locale.getDefault()).format(java.util.Date()),
                    customer.name,projectLabel,totalAmount,invoiceReference,workYear,workWeek,proj?.code.orEmpty(),
                    customer.btw.filter{it.isLetterOrDigit()}.uppercase(java.util.Locale.ROOT),environment,
                    sandboxReplacement=environment==InvoiceEnvironment.SANDBOX&&state.sentInvoices.any{old->
                        state.isReleasedSandboxInvoice(old)&&old.workYear==workYear&&old.workWeek==workWeek&&
                            resolveProject(state,old.projectName)==proj
                    })
                val connection=withContext(Dispatchers.IO){
                    BillitInvoiceTransport.credentials(ctx,state,environment).also{c->
                        BillitCreationGate.validate(environment,invoiceNumber,workYear,workWeek,approvedProduction,c.partyId,approvedPartyId)
                        if(environment==InvoiceEnvironment.PRODUCTION){
                            require(selectedWorkYear!=null&&selectedWorkWeek!=null&&expectedWorkRevision!=null&&expectedExpenses!=null){"Canlı faturanın çalışma dönemi ve tutarı yeniden onaylanmalı."}
                            BillitLiveReadOnly.verify(c,state)
                        }
                    }
                }
                val pending=PendingBillitInvoice.create(invoice,connection.partyId,subtotalAmount)
                require(btwRate in listOf(0.0,6.0,9.0,12.0,21.0)&&(!reverseCharge||btwRate==0.0)&&
                    kotlin.math.abs(r2(subtotalAmount+r2(subtotalAmount*btwRate/100.0))-totalAmount)<.005){"Fatura vergi ve toplam tutarları uyuşmuyor."}
                val jsonPayload = JSONObject().apply {
                    put("OrderType", "Invoice")
                    put("OrderDirection", "Income")
                    put("OrderNumber", invoiceNumber)
                    put("ExternalProviderID", pending.key)
                    put("Currency", "EUR")
                    if (invoiceReference.isNotBlank()) put("Reference", invoiceReference)
                    if (reverseCharge && btwRate == 0.0) put("VentilationCode", "21")
                    put("OrderDate", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()))
                    put("ExpiryDate", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000)))

                    // IBAN ve BIC BİLGİLERİ EKLENDİ
                    put("IBAN", state.compIban)
                    put("BIC", state.compBic)

                    val custObj = JSONObject().apply {
                        put("Name", customer.name)
                        put("VATNumber", customer.btw.trim())
                        
                        // ADRES BİLGİSİ PARÇALANDIRILDI
                        run {
                            val addressObj = JSONObject().apply {
                                put("AddressType", "InvoiceAddress")
                                put("Name", customer.name)
                                put("Street", customer.street) // Ayarlar'dan gelen sokak
                                put("StreetNumber", customer.houseNumber) // Ayarlar'dan gelen kapı no
                                put("Zipcode", customer.zipCode) // Ayarlar'dan gelen posta kodu
                                put("City", customer.city) // Ayarlar'dan gelen şehir
                                put("CountryCode", if (customer.btw.filter { it.isLetterOrDigit() }.uppercase() in setOf("NL857297582B02", "BE1004539918") && customer.city.equals("Best", ignoreCase = true)) "NL" else customer.country) // Ayarlar'dan gelen ülke
                            }
                            val addressesArray = JSONArray().put(addressObj)
                            put("Addresses", addressesArray)
                        }
                        put("PartyType", "Customer")
                    }
                    put("Customer", custObj)

                    val linesArray = JSONArray()
                    val lineObj = JSONObject().apply {
                        put("Description", description.ifBlank { "Uitgevoerde werken: $projectLabel" })
                        put("Quantity", 1)
                        put("UnitPriceExcl", subtotalAmount)
                        put("VATPercentage", btwRate)
                    }
                    linesArray.put(lineObj)
                    put("OrderLines", linesArray)
                }
                // A failed read-only preflight must not leave a fake pending POST.
                val existing=withContext(Dispatchers.IO){BillitInvoiceTransport.find(connection,pending)}
                // Mail-derived orders are rechecked just before the local
                // reservation. No provider write or journal on failed preflight.
                beforeReserve?.invoke()
                DataFiles.withLock{
                    check(Store.load(ctx)==state){"Firma veya fatura ayarları değişti. Tekrar kontrol edin."}
                    check(expectedWorkRevision==null||WeekStore.changes.value==expectedWorkRevision){"Saatler değişti; tutarı yeniden onaylayın."}
                    check(expectedExpenses==null||ExpenseStore.load(ctx)["$workYear-W$workWeek"].orEmpty()==expectedExpenses){"Giderler değişti; tutarı yeniden onaylayın."}
                    BillitInvoiceJournal.reserve(ctx,pending)
                }
                val (record,verified)=withContext(Dispatchers.IO){
                    if(existing!=null)pending to existing
                    else{
                        val id=BillitInvoiceTransport.postInvoice(connection,pending,jsonPayload,approvedProduction,approvedPartyId)
                        val accepted=BillitInvoiceJournal.acknowledge(ctx,pending,id)
                        accepted to BillitInvoiceTransport.detail(connection,accepted,id)
                    }
                }
                val merged=BillitInvoiceJournal.complete(ctx,record,verified)
                onSuccess(merged)
                Toast.makeText(ctx,if(environment==InvoiceEnvironment.PRODUCTION)"Canlı fatura Billit'te doğrulandı: $invoiceNumber. Teslim durumunu ayrıca kontrol edin."
                    else "Fatura Billit sandbox'a kaydedildi. Sıra: $invoiceNumber",Toast.LENGTH_LONG).show()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val blocked=runCatching{BillitInvoiceJournal.read(ctx)!=null}.getOrDefault(true)
                Toast.makeText(ctx,if(blocked)"Billit sonucu doğrulanamadı. Faturalar ekranından yarım kalan işlemi kontrol edin; tekrar gönderim engellendi."
                    else "Fatura işlemi başlatılamadı: "+(e.message?:"Kontrol gerekli."),Toast.LENGTH_LONG).show()
            }finally{TeamCorrectionSync.endInvoice();onFinished()}
        }
    }
}
