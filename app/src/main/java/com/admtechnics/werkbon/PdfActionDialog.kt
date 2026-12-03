package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

@Composable
fun PdfActionDialog(file: File, close: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(onDismissRequest = close, shape = RoundedCornerShape(24.dp), title = { Text("PDF İşlemleri") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Görüntüle" to Icons.Default.Visibility, "İndir (Kaydet)" to Icons.Default.Download, "Paylaş" to Icons.Default.Share).forEachIndexed { index, item ->
                OutlinedButton(onClick = { close(); when(index) { 0 -> viewPdf(ctx, file); 1 -> savePdfToDownloads(ctx, file); 2 -> sharePdf(ctx, file) } }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(item.second, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text(item.first, Modifier.weight(1f))
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Kapat") } })
}
