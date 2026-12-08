package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

/** Shared PDF sheet: all three actions stay visible, with the same icon and row geometry. */
@Composable
fun PdfActionDialog(file: File, onExport: () -> Unit = {}, close: () -> Unit) {
    val ctx = LocalContext.current
    AdmSheet("PDF işlemleri", close, file.name) {
        AdmCard(padding = 0.dp) {
            AdmListRow("Görüntüle", "PDF dosyasını aç", Icons.Default.Visibility, onClick = { close(); viewPdf(ctx, file) })
            AdmDivider()
            AdmListRow("İndir ve kaydet", "Telefonun İndirilenler klasörüne kaydet", Icons.Default.Download, onClick = { onExport(); close(); savePdfToDownloads(ctx, file) })
            AdmDivider()
            AdmListRow("Paylaş", "E-posta veya başka bir uygulama ile gönder", Icons.Default.Share, onClick = { onExport(); close(); sharePdf(ctx, file) })
        }
        AdmAction("Kapat", close, Modifier.fillMaxWidth(), primary = false)
    }
}
