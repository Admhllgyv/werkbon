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
        onResult: (Boolean, String) -> Unit
    ) {
        val apiKey = state.billitApiKey
        val partyId = state.billitPartyId

        if (apiKey.isEmpty() || partyId.isEmpty()) {
            Toast.makeText(ctx, "Lütfen Ayarlar'dan Billit API ve Party ID bilgilerini girin.", Toast.LENGTH_LONG).show()
            return
        }

        thread {
            try {
                val proj = state.projects.find { "${it.code} - ${it.name}" == projectLabel }
                val customer = state.customers.find { it.name == proj?.customerName }

                // Billit'in istediği JSON formatını oluşturuyoruz
                val jsonPayload = JSONObject().apply {
                    put("OrderType", "Invoice")
                    put("OrderDirection", "Income")
                    put("OrderNumber", invoiceNumber)
                    put("OrderDate", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()))
                    put("ExpiryDate", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000))) // 30 gün vade

                    // Müşteri Bilgileri
                    val custObj = JSONObject().apply {
                        put("Name", customer?.name ?: (proj?.customerName ?: "Onbekende Klant"))
                        if (customer?.btw?.isNotBlank() == true) put("VATNumber", customer.btw)
                        put("PartyType", "Customer")
                    }
                    put("Customer", custObj)

                    // Fatura Kalemleri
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

                // Sandbox (Test) API adresi
                val url = URL("https://api.sandbox.billit.be/v1/orders")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                conn.setRequestProperty("Accept", "application/json")
                
                // DÜZELTİLEN BAŞLIKLAR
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
                    (ctx as? MainActivity)?.runOnUiThread {
                        onResult(true, "Fatura Billit sistemine başarıyla aktarıldı (Taslak).")
                    }
                } else {
                    val errorStream = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    (ctx as? MainActivity)?.runOnUiThread {
                        onResult(false, "Billit Hatası ($responseCode): $errorStream")
                    }
                }
            } catch (e: Exception) {
                (ctx as? MainActivity)?.runOnUiThread {
                    onResult(false, "Bağlantı Hatası: ${e.message}")
                }
            }
        }
    }
}
