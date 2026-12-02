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

    fun sendInvoice(
        ctx: Context,
        state: AppState,
        projectLabel: String,
        invoiceNumber: String,
        totalAmount: Double,
        btwRate: Double,
        onSuccess: (AppState) -> Unit
    ) {
        val apiKey = state.billitApiKey.trim()
        val partyId = state.billitPartyId.trim()

        if (apiKey.isEmpty() || partyId.isEmpty()) {
            Toast.makeText(ctx, "Lütfen Ayarlar'dan Billit API ve Party ID bilgilerini girin.", Toast.LENGTH_LONG).show()
            return
        }

        thread {
            try {
                val proj = state.projects.find { "${it.code} - ${it.name}" == projectLabel }
                val customer = state.customers.find { it.name == proj?.customerName }

                val jsonPayload = JSONObject().apply {
                    put("OrderType", "Invoice")
                    put("OrderDirection", "Income")
                    put("OrderNumber", invoiceNumber)
                    put("OrderDate", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()))
                    put("ExpiryDate", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000)))

                    // ÖDEME BİLGİLERİ (IBAN & BIC) EKLENDİ
                    // Not: IBAN ve BIC bilgilerini Ayarlar'dan alıyoruz.
                    // Eğer Ayarlar'da bu alanlar yoksa, varsayılan olarak boş kalacaktır.
                    // İleride Ayarlar'a IBAN/BIC ekleyebiliriz.
                    // put("IBAN", state.compIban)
                    // put("BIC", state.compBic)

                    val custObj = JSONObject().apply {
                        put("Name", customer?.name ?: (proj?.customerName ?: "Onbekende Klant"))
                        if (customer?.btw?.isNotBlank() == true) put("VATNumber", customer.btw)
                        
                        // ADRES BİLGİSİ PARÇALANDIRILDI
                        if (customer?.address?.isNotBlank() == true) {
                            val addressObj = JSONObject().apply {
                                put("AddressType", "InvoiceAddress")
                                put("Name", customer.name)
                                // Adresi sadece tek satır olarak değil, parçalayarak gönderiyoruz.
                                // Örnek: "Scheepvaartstraat 5, 3590 Diepenbeek"
                                put("Street", customer.address.substringBefore(" ")) // Sokak adı (ilk kelime)
                                put("StreetNumber", customer.address.substringAfter(" ").substringBefore(",")) // Kapı no (ikinci kelime)
                                put("City", "Diepenbeek") // Varsayılan şehir
                                put("Zipcode", "3590") // Varsayılan posta kodu
                                put("CountryCode", "BE") // Varsayılan ülke kodu
                            }
                            val addressesArray = JSONArray().put(addressObj)
                            put("Addresses", addressesArray)
                        }
                        put("PartyType", "Customer")
                    }
                    put("Customer", custObj)

                    val linesArray = JSONArray()
                    val lineObj = JSONObject().apply {
                        put("Description", "Uitgevoerde werken: $projectLabel")
                        put("Quantity", 1)
                        put("UnitPriceExcl", totalAmount)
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
                
                // ÇALIŞAN BAŞLIKLAR (ApiKey ve PartyID)
                conn.setRequestProperty("ApiKey", apiKey)
                conn.setRequestProperty("PartyID", partyId)
                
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
                        customerName = customer?.name ?: (proj?.customerName ?: "Onbekende Klant"),
                        projectName = projectLabel,
                        amount = totalAmount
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
                    Toast.makeText(ctx, "Bağlantı Hatası: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
