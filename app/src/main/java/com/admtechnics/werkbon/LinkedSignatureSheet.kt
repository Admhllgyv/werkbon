package com.admtechnics.werkbon

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun LinkedSignatureSheet(link: ManagerAppLink, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val connection = remember(link) { TeamCredentials.load(context) }
    val verified = connection?.takeIf { link.matchesPortal(it.url) }
    var signature by remember(link) { mutableStateOf<JSONObject?>(null) }
    var image by remember(link) { mutableStateOf<ImageBitmap?>(null) }
    var error by remember(link) { mutableStateOf("") }
    LaunchedEffect(verified, link) {
        if (verified == null) return@LaunchedEffect
        try {
            val api = TeamApi(verified)
            val record = api.json("/api/admin/period-signatures/${TeamApi.id(link.requestId)}").getJSONObject("signature")
            require(record.getString("id") == link.requestId) { "Bağlantıdaki imza doğrulanamadı." }
            signature = record
            val bytes = api.signatureImage(link.requestId)
            image = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
            require(image != null) { "İmza görüntüsü açılamadı." }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = problem.message ?: "İmza alınamadı."
        }
    }
    AdmSheet("Müşteri imzası", onDismiss, "Werkbon · Ekip") {
        when {
            connection == null -> Text("İmzayı açmak için Werkbon’da yönetici hesabınıza bağlanın.")
            verified == null -> Text("Bu bağlantı kayıtlı Ekip sunucunuza ait değil.")
            image == null && error.isBlank() -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        signature?.let { record ->
            AdmCard {
                AdmSection("${record.getString("projectCode")} · ${record.getString("projectName")}", Icons.Default.Edit)
                Text("${record.getString("startDate")} – ${record.getString("endDate")}",style = MaterialTheme.typography.bodyMedium)
                AdmListRow(record.getString("signerName"),"İmzalayan",Icons.Default.PersonOutline)
                Text(when {
                    record.optBoolean("superseded") -> "Bu dönemin daha yeni bir imza sürümü var."
                    record.optBoolean("valid") -> "Kayıtlı çalışma saatleriyle eşleşiyor."
                    else -> "Çalışma saatleri değişmiş olabilir. İmza kapsamını kontrol edin."
                },style = MaterialTheme.typography.bodySmall)
            }
        }
        image?.let { Image(it,"Müşteri imzası",Modifier.fillMaxWidth().heightIn(max=180.dp)) }
        if (error.isNotBlank()) Text(error,color = MaterialTheme.colorScheme.error)
    }
}
