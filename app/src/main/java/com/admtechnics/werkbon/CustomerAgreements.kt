package com.admtechnics.werkbon

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.IsoFields

/** One explicit hourly agreement per customer's billing (ISO-week) year. */
data class CustomerAgreement(val year: Int, val hourlyRate: Double, val reference: String = "") {
    init {
        require(year in 2000..2100) { "Anlaşma yılı 2000–2100 arasında olmalı." }
        require(hourlyRate.isFinite() && hourlyRate >= 0.0 && hourlyRate <= 1_000_000 &&
            BigDecimal.valueOf(hourlyRate).stripTrailingZeros().scale() <= 2) {
            "Anlaşma ücreti en fazla iki ondalık basamaklı geçerli bir tutar olmalı."
        }
        require(reference.length <= 500) { "Anlaşma notu en fazla 500 karakter olmalı." }
    }
}

/** Migration only: preserve the prior hard-coded rule for legacy full-name FVDL cards.
 * An explicitly saved empty list is different from a missing legacy field. */
fun legacyCustomerAgreements(name: String): List<CustomerAgreement> =
    if (name.contains("FRIED VAN DE LAAR", ignoreCase = true))
        listOf(CustomerAgreement(2026, 46.61), CustomerAgreement(2027, 48.0))
    else emptyList()

internal fun validatedCustomerAgreements(values: List<CustomerAgreement>): List<CustomerAgreement> {
    require(values.map { it.year }.distinct().size == values.size) {
        "Aynı müşteri için bir yılda yalnızca bir anlaşma olabilir."
    }
    return values
}

internal fun customerAgreementsJson(values: List<CustomerAgreement>): JSONArray =
    JSONArray().apply {
        validatedCustomerAgreements(values).forEach { agreement ->
            put(JSONObject().put("year", agreement.year).put("hourlyRate", agreement.hourlyRate)
                .put("reference", agreement.reference))
        }
    }

internal fun parseCustomerAgreements(array: JSONArray): List<CustomerAgreement> =
    validatedCustomerAgreements((0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val rawYear = item.get("year")
        val rawRate = item.get("hourlyRate")
        val ref = if (item.has("reference")) item.get("reference") else ""
        require(rawYear is Number && rawYear.toDouble().isFinite() &&
            rawYear.toDouble() == rawYear.toInt().toDouble() && rawRate is Number && ref is String) {
            "Müşteri anlaşması okunamadı."
        }
        CustomerAgreement(rawYear.toInt(), rawRate.toDouble(), ref)
    })

internal fun currentBillingYear(): Int = LocalDate.now().get(IsoFields.WEEK_BASED_YEAR)

internal fun parseAgreementPrice(input: String): Double {
    val clean = input.trim().replace(',', '.')
    require(Regex("[0-9]+(?:\\.[0-9]{1,2})?").matches(clean)) {
        "Saatlik anlaşma bedelini örneğin 46,61 biçiminde girin."
    }
    return clean.toDoubleOrNull()?.takeIf { it.isFinite() && it <= 1_000_000 }
        ?: throw IllegalArgumentException("Saatlik anlaşma bedeli geçersiz.")
}
