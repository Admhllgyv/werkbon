package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Shared PDF sheet: all three actions stay visible, with the same icon and row geometry. */
@Composable
fun PdfActionDialog(file: File, onExport: () -> Unit = {}, preferredName: String? = null, onCreateProforma: (() -> Unit)? = null, close: () -> Unit) {
    val ctx = LocalContext.current
    val displayName = rememberPdfExportName(file, preferredName)
    AdmSheet("PDF işlemleri", close, displayName) {
        AdmCard(padding = 0.dp) {
            AdmListRow("Görüntüle", "PDF dosyasını aç", Icons.Default.Visibility, onClick = { close(); viewPdf(ctx, file) })
            AdmDivider()
            AdmListRow("İndir ve kaydet", "Telefonun İndirilenler klasörüne kaydet", Icons.Default.Download, onClick = { onExport(); close(); savePdfToDownloads(ctx, file, preferredName) })
            AdmDivider()
            AdmListRow("Paylaş", "E-posta veya başka bir uygulama ile gönder", Icons.Default.Share, onClick = { onExport(); close(); sharePdf(ctx, file, preferredName) })
            if(onCreateProforma!=null){
                AdmDivider()
                AdmListRow("Manuel proforma oluştur","Bu projenin güncel saat ve fişlerinden hazırla",Icons.Default.Description,
                    onClick={close();onCreateProforma()})
            }
        }
        AdmAction("Kapat", close, Modifier.fillMaxWidth(), primary = false)
    }
}

@Composable
internal fun rememberPdfExportName(file: File, preferredName: String? = null): String? {
    val ctx = LocalContext.current
    val label by produceState<String?>(null, file, preferredName) {
        value = withContext(Dispatchers.IO) {
            runCatching { pdfExportName(ctx, file, preferredName) }.getOrDefault(file.name)
        }
    }
    return label
}
