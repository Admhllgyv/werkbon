package com.admtechnics.werkbon

import android.content.Context
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object BillitManager {

    fun duplicateWork(state: AppState, projectLabel: String, year: Int, week: Int): SentInvoice? {
        val project = state.projects.find { "${it.code} - ${it.name}" == projectLabel } ?: return null
        val customer = state.customers.singleOrNull { it.name.trim().equals(project.customerName.trim(), true) } ?: return null
        val vat = customer.btw.filter { it.isLetterOrDigit() }.uppercase()
        return state.sentInvoices.firstOrNull { inv ->
            val period = Regex("^(\\d{4})W(\\d{1,2})-").find(inv.invoiceNumber)
            val oldYear = if (inv.workYear > 0) inv.workYear else period?.groupValues?.get(1)?.toIntOrNull()
            val oldWeek = if (inv.workWeek > 0) inv.workWeek else period?.groupValues?.get(2)?.toIntOrNull()
            val sameCustomer = if (inv.workCustomerVat.isNotBlank()) inv.workCustomerVat == vat else inv.customerName.trim().equals(customer.name.trim(), true)
            val oldCode = inv.workProjectCode.ifBlank { inv.projectName.substringBefore(" - ") }
            sameCustomer && oldYear == year && oldWeek == week && (oldCode.equals(project.code, true) || inv.projectName.equals(projectLabel, true))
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
        onSuccess: (AppState) -> Unit
    ) {
        val apiKey = state.billitApiKey.trim()
        val partyId = state.billitPartyId.trim()

        if (apiKey.isEmpty() || partyId.isEmpty()) {
            Toast.makeText(ctx, "Lütfen Ayarlar'dan Billit API ve Party ID bilgilerini girin.", Toast.LENGTH_LONG).show()
            onFinished()
            return
        }

        val proj = state.projects.find { "${it.code} - ${it.name}" == projectLabel }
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
        val workYear = period?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val workWeek = period?.groupValues?.get(2)?.toIntOrNull() ?: 0
        if (duplicateWork(state, projectLabel, workYear, workWeek) != null) {
            Toast.makeText(ctx, "Bu çalışma daha önce faturalanmış.", Toast.LENGTH_LONG).show()
            onFinished()
            return
        }
        try { TeamCorrectionSync.beginInvoice(ctx,expectedWorkRevision) }
        catch(e:Exception) {
            Toast.makeText(ctx,e.message?:"Saat düzeltmesi devam ediyor.",Toast.LENGTH_LONG).show()
            onFinished();return
        }
        thread {
            try {

                val jsonPayload = JSONObject().apply {
                    put("OrderType", "Invoice")
                    put("OrderDirection", "Income")
                    put("OrderNumber", invoiceNumber)
                    if (reference.isNotBlank()) put("Reference", reference)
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

                // SANDBOX (TEST) ADRESİ
                val url = URL("https://api.sandbox.billit.be/v1/orders")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                conn.setRequestProperty("Accept", "application/json")
                
                // ÇALIŞAN BAŞLIKLAR
                conn.setRequestProperty("ApiKey", apiKey)
                conn.setRequestProperty("PartyID", partyId)
                
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.doOutput = true

                val os = conn.outputStream
                val writer = OutputStreamWriter(os, "UTF-8")
                writer.write(jsonPayload.toString())
                writer.flush()
                writer.close()

                val responseCode = conn.responseCode

                if (responseCode in 200..299) {
                    val newInvoice = SentInvoice(
                        invoiceNumber = invoiceNumber,
                        date = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date()),
                        customerName = customer.name,
                        projectName = projectLabel,
                        amount = totalAmount,
                        reference = reference,
                        workYear = workYear,
                        workWeek = workWeek,
                        workProjectCode = proj?.code.orEmpty(),
                        workCustomerVat = customer.btw.filter { it.isLetterOrDigit() }.uppercase(),
                        environment = InvoiceEnvironment.SANDBOX
                    )
                    val newState = state.copy(sentInvoices = state.sentInvoices + newInvoice)
                    
                    (ctx as? MainActivity)?.runOnUiThread {
                        onSuccess(newState)
                        Toast.makeText(ctx, "Fatura Billit'e aktarıldı. Sıra: $invoiceNumber", Toast.LENGTH_LONG).show()
                    }
                } else {
                    val errorStream = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    (ctx as? MainActivity)?.runOnUiThread {
                        Toast.makeText(ctx, "Billit Hatası ($responseCode): $errorStream", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                (ctx as? MainActivity)?.runOnUiThread {
                    Toast.makeText(ctx, "Bağlantı sonucu belirsiz. Tekrar göndermeden Billit listesini kontrol edin: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                val activity=ctx as? MainActivity
                if(activity!=null)activity.runOnUiThread { TeamCorrectionSync.endInvoice();onFinished() }
                else TeamCorrectionSync.endInvoice()
            }
        }
    }
}
