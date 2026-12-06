package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.UUID

/** Edits are kept in the same customer draft; closing the sheet discards unsaved changes. */
internal data class AgreementDraft(val id: String, val year: String, val rate: String, val reference: String) {
    companion object {
        fun from(value: CustomerAgreement) =
            AgreementDraft(UUID.randomUUID().toString(), value.year.toString(), fmt(value.hourlyRate), value.reference)
    }
    fun toAgreement(): CustomerAgreement = CustomerAgreement(
        year.trim().takeIf { it.matches(Regex("[0-9]{4}")) }?.toIntOrNull()
            ?: throw IllegalArgumentException("Anlaşma yılını dört haneli girin."),
        parseAgreementPrice(rate), reference.trim()
    )
}

@Composable
internal fun CustomerAgreementFields(values: List<AgreementDraft>, standardRate: String,
                                     onChange: (List<AgreementDraft>) -> Unit) {
    val usedYears = values.mapNotNull { it.year.toIntOrNull() }.toSet()
    val nextYear = (currentBillingYear().coerceIn(2000,2100)..2100).firstOrNull { it !in usedYears }
        ?: (2000..2100).firstOrNull { it !in usedYears }
    AdmCard {
        AdmSection("Yıllık ücret anlaşmaları", Icons.Default.Payments)
        Text("Her çalışma yılına bir anlaşma bedeli tanımlayın. Geçmişte kaydedilmiş faturalar ve proformalar değiştirilmez.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (values.isEmpty()) Text("Henüz ayrı yıllık anlaşma yok.", style = MaterialTheme.typography.bodySmall)
        values.forEachIndexed { index, item ->
            key(item.id) {
                if (index > 0) AdmDivider()
                fun change(updated: AgreementDraft) = onChange(values.map { if(it.id==item.id) updated else it })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdmField("Anlaşma yılı", item.year, { change(item.copy(year=it)) },
                        modifier=Modifier.weight(1f), keyboardType=KeyboardType.Number)
                    AdmField("Saatlik bedel (€)", item.rate, { change(item.copy(rate=it)) },
                        modifier=Modifier.weight(1f), keyboardType=KeyboardType.Decimal)
                }
                AdmField("Sözleşme referansı / not (isteğe bağlı)", item.reference,
                    { change(item.copy(reference=it)) }, multiline=true)
                TextButton(onClick = { onChange(values.filterNot { it.id==item.id }) },
                    modifier=Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.DeleteOutline, contentDescription=null, modifier=Modifier.size(18.dp),
                        tint=MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(6.dp))
                    Text("Anlaşmayı sil", color=MaterialTheme.colorScheme.error)
                }
            }
        }
        AdmAction("Anlaşma ekle", {
            if(nextYear!=null) onChange(values+AgreementDraft(UUID.randomUUID().toString(),
                nextYear.toString(), standardRate, ""))
        }, Modifier.fillMaxWidth(), Icons.Default.Add, primary=false, enabled=nextYear!=null)
        Text("Ekleme, düzenleme ve silme işlemleri Müşteriyi kaydet düğmesiyle uygulanır.",
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
