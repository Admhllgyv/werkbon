package com.admtechnics.werkbon

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class RestoreChoice(val file: File, val preview: BackupPreview, val imported: Boolean)

/** Column content: the host supplies the same scrolling surface as the other settings pages. */
@Composable
fun BackupScreen(onRestored: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by remember(ctx) { BackupManager.observe(ctx) }.collectAsState()
    var busy by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var backups by remember { mutableStateOf(emptyList<File>()) }
    var showLocal by rememberSaveable { mutableStateOf(false) }
    var removeFolder by rememberSaveable { mutableStateOf(false) }
    var exportPath by rememberSaveable { mutableStateOf("") }
    var choice by remember { mutableStateOf<RestoreChoice?>(null) }
    fun operation(title: String, block: suspend () -> Unit) {
        if (busy.isNotBlank()) return
        busy = title; message = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "İşlem tamamlanamadı." }
            finally { busy = "" }
        }
    }
    fun inspect(file: File, imported: Boolean) {
        operation("Yedek doğrulanıyor") {
            try {
                val preview = withContext(Dispatchers.IO) { BackupManager.inspectBackup(ctx, file) }
                choice = RestoreChoice(file, preview, imported)
            } catch (e: Exception) { if (imported) file.delete(); throw e }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val selected = exportPath; exportPath = ""
        if (uri != null && selected.isNotBlank()) operation("Dış kopya yazılıyor ve doğrulanıyor") {
            withContext(Dispatchers.IO) { BackupManager.writeAndVerify(ctx, File(selected), uri) }
            Toast.makeText(ctx, "Yedek dosyası yazıldı ve geri okunarak doğrulandı.", Toast.LENGTH_LONG).show()
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) operation("Yedek okunuyor ve doğrulanıyor") {
            val file = withContext(Dispatchers.IO) { BackupManager.importFile(ctx, uri) }
            try {
                val preview = withContext(Dispatchers.IO) { BackupManager.inspectBackup(ctx, file) }
                choice = RestoreChoice(file, preview, true)
            } catch (e: Exception) { file.delete(); throw e }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) operation("Yedek klasörü bağlanıyor") {
            withContext(Dispatchers.IO) {
                BackupManager.configureExternal(ctx, uri)
                BackupManager.createBackup(ctx, isAuto = true, reason = "Dış klasör bağlandı")
            }
        }
    }
    LaunchedEffect(status.lastLocalAt, status.localCount, busy) {
        backups = withContext(Dispatchers.IO) { BackupManager.availableBackups(ctx) }
    }

    AdmCard {
        AdmSection("Otomatik yedekleme", Icons.Default.VerifiedUser)
        Text(if (status.running) "Yedekleme sürüyor…" else if (status.pendingChanges) "Son değişiklikler yedek bekliyor" else "Son kayıtlar telefonda yedeklendi",
            style = MaterialTheme.typography.titleSmall)
        BackupInfo("Telefonda son doğrulama", backupDate(status.lastLocalAt))
        if (status.externalConfigured) BackupInfo("Seçilen klasöre son kopya", backupDate(status.lastExternalAt))
        Text("Kayıt değişince kısa süre içinde, uygulama açıldığında ve arka plana geçtiğinde yedek hazırlanır. Ayrıca Android'in izin verdiği aralıklarla çalışır (en az 15 dakika); pil ve sistem koşulları işi geciktirebilir.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AdmAction("Şimdi yedekle", { operation("Tam yedek hazırlanıyor") {
            withContext(Dispatchers.IO) { BackupManager.createBackup(ctx, reason = "Kullanıcı isteği") }
            Toast.makeText(ctx, "Tam yedek oluşturuldu ve doğrulandı.", Toast.LENGTH_SHORT).show()
        } }, icon = Icons.Default.Backup, enabled = busy.isBlank())
    }

    if (message.isNotBlank()) BackupNotice(message, error = true)
    if (status.localError.isNotBlank()) BackupNotice(status.localError, error = true)
    if (status.externalError.isNotBlank()) BackupNotice(status.externalError, error = true)
    if (status.warning.isNotBlank()) BackupNotice(status.warning)

    AdmCard {
        AdmSection("Uygulama dışındaki klasör", Icons.Default.FolderCopy)
        if (status.externalConfigured) {
            Text(status.externalName, style = MaterialTheme.typography.titleSmall)
            Text("Yeni yedekler bu klasördeki ADM_Technics_Yedekler bölümüne kopyalanır ve geri okunarak kontrol edilir. Klasör telefonun içindeyse cihaz kaybına karşı korumaz. Telefon dışında koruma için kopyayı bilgisayara aktarın veya sağlayıcınızın bulut eşitlemesini kontrol edin.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text("Doğrulanan kopyalar şu anda telefonda", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text("Uygulama silinir veya telefon kaybolursa yerel yedekler de kaybolabilir. Otomatik ikinci kopya için erişilebilir bir dış klasör seçin. Dosya seçicide her bulut sağlayıcısı klasör erişimi sunmayabilir.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AdmAction(if (status.externalConfigured) "Yedek klasörünü değiştir" else "Otomatik kopya için klasör seç", { folder.launch(null) },
            icon = Icons.Default.CreateNewFolder, primary = false, enabled = busy.isBlank())
        if (status.externalConfigured) TextButton(onClick = { removeFolder = true }) { Text("Bu klasöre otomatik kopyalamayı durdur") }
    }

    AdmCard {
        AdmSection("Yedek dosyaları", Icons.Default.Inventory2)
        Text("Müşteriler, projeler, çalışma kayıtları, fişler ve görselleri, logolar, PDF asılları ile belge geçmişi aynı ZIP dosyasında saklanır.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AdmAction("Tam yedeği dosyaya kaydet", { operation("Dışa aktarılacak yedek hazırlanıyor") {
            val file = withContext(Dispatchers.IO) { BackupManager.createBackup(ctx, reason = "Dosyaya aktarım") }
            exportPath = file.absolutePath
            export.launch(file.name)
        } }, icon = Icons.Default.SaveAlt, primary = false, enabled = busy.isBlank())
        AdmAction("Yedek dosyasından geri yükle", { import.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "text/plain")) },
            icon = Icons.Default.Restore, primary = false, enabled = busy.isBlank())
        AdmAction("Telefondaki yedekler (${backups.size})", { showLocal = true }, icon = Icons.Default.History,
            primary = false, enabled = busy.isBlank() && backups.isNotEmpty())
        Text("Telefonda en yeni 20 yedeğe kadar, toplam yaklaşık 750 MB sınırıyla saklanır; son iki doğrulanmış yedek korunur. Seçilen dış klasörde en yeni 30 kopya tutulur. Eski JSON yedekleri de içe aktarılabilir; görsel veya PDF içermezler.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("ZIP, Billit bağlantı bilgileri dahil uygulama verilerini içerir. Yedek klasörünü yalnızca güvendiğiniz kişilerle paylaşın.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (showLocal) AdmSheet("Telefondaki yedekler", { showLocal = false }, "Bir yedeği seçerek önce içeriğini doğrulayın.") {
        backups.forEach { file ->
            AdmListRow(backupDate(file.lastModified()), "${if (file.extension == "json") "Eski JSON" else "Tam ZIP"} · ${backupSize(file.length())}", Icons.Default.FolderZip,
                onClick = { showLocal = false; inspect(file, false) })
            AdmDivider()
        }
    }
    if (removeFolder) AdmConfirm("Dış kopyalama durdurulsun mu?", "Telefondaki yedekleme devam eder. Dış klasörde bulunan mevcut dosyalar silinmez.",
        "Durdur", {
            removeFolder = false
            operation("Klasör bağlantısı kaldırılıyor") { withContext(Dispatchers.IO) { BackupManager.removeExternal(ctx) } }
        }, { removeFolder = false })
    choice?.let { selected ->
        fun dismiss() { if (selected.imported) selected.file.delete(); choice = null }
        AdmConfirm("Doğrulanan yedeği geri yükle", buildString {
            append("${backupDate(selected.preview.createdAt)} tarihli yedek doğrulandı (${selected.preview.fileCount} dosya).\n\n")
            append(if (selected.preview.legacy) "Yedekte bulunan kayıtlar mevcut kayıtların yerini alır. Telefondaki görsel ve PDF dosyaları korunur."
                else "Mevcut kayıtlar ve ilgili dosyalar bu yedekteki sürümle değiştirilir. İşlemden önce mevcut dosyalar kurtarma kopyasına alınır.")
            append("\n\nGeri yüklemeden sonra otomatik portal eşitlemesi duraklatılır; kayıtları karşılaştırmadan sunucuya gönderilmez.")
            if (selected.preview.warning.isNotBlank()) append("\n\n${selected.preview.warning}")
        }, "Geri yükle", {
            choice = null
            operation("Kayıtlar ve dosyalar geri yükleniyor") {
                withContext(Dispatchers.IO) { BackupManager.restoreData(ctx, selected.file) }
                if (selected.imported) selected.file.delete()
                onRestored()
                Toast.makeText(ctx, "Yedek geri yüklendi. Portal eşitlemesi duraklatıldı.", Toast.LENGTH_LONG).show()
            }
        }, ::dismiss, destructive = true)
    }
    if (busy.isNotBlank()) Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        AdmCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Text(busy, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            }
            Text("Dosyalar doğrulanırken lütfen bekleyin.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun BackupInfo(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
@Composable private fun BackupNotice(message: String, error: Boolean = false) {
    AdmCard {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(if (error) Icons.Default.ErrorOutline else Icons.Default.Info, null,
                tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        }
    }
}
private fun backupDate(time: Long): String = if (time <= 0) "Henüz doğrulanmış kopya yok" else SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("tr", "TR")).format(Date(time))
private fun backupSize(bytes: Long): String = if (bytes < 1024 * 1024) "${(bytes / 1024).coerceAtLeast(1)} KB" else String.format(Locale("tr", "TR"), "%.1f MB", bytes / (1024.0 * 1024))
