package com.admtechnics.werkbon

import org.json.JSONObject

/** Editable customer policy. These preferences do not themselves enable an external transport. */
data class CustomerWorkflow(
    val signatureRequired: Boolean = false,
    val bestellingRequired: Boolean = false,
    val bestellingMailTracking: Boolean = false,
    val signatureReminder: Boolean = false,
    val whatsappUpdates: Boolean = true
) {
    internal fun toJson(): JSONObject = JSONObject()
        .put("signatureRequired",signatureRequired)
        .put("bestellingRequired",bestellingRequired)
        .put("bestellingMailTracking",bestellingMailTracking)
        .put("signatureReminder",signatureReminder)
        .put("whatsappUpdates",whatsappUpdates)

    companion object {
        internal fun fromJson(json: JSONObject): CustomerWorkflow {
            fun bool(key: String, default: Boolean): Boolean {
                if (!json.has(key)) return default
                val value=json.get(key)
                require(value is Boolean) { "Müşteri işlem ayarı okunamadı: $key" }
                return value
            }
            return CustomerWorkflow(
                signatureRequired=bool("signatureRequired",false),
                bestellingRequired=bool("bestellingRequired",false),
                bestellingMailTracking=bool("bestellingMailTracking",false),
                signatureReminder=bool("signatureReminder",false),
                whatsappUpdates=bool("whatsappUpdates",true)
            )
        }
    }
}
