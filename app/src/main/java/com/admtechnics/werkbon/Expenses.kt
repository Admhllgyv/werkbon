package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Expense(
    val id: String, val day: Int, val project: String, val category: String, val amount: Double, val image: String
)

object ExpenseStore {
    private const val FILE_NAME = "werkbon_expenses.json"
    fun load(ctx: Context): Map<String, List<Expense>> {
        val raw = DataFiles.readText(ctx, FILE_NAME) ?: return emptyMap()
        val json = JSONObject(raw)
        val weeks = LinkedHashMap<String, List<Expense>>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next(); val rows = json.getJSONArray(key)
            weeks[key] = (0 until rows.length()).map { index ->
                val item = rows.getJSONObject(index)
                Expense(item.getString("id"), item.getInt("day"), item.getString("project"), item.getString("category"), item.optDouble("amount", 0.0), item.optString("image", ""))
            }
        }
        return weeks
    }
    fun save(ctx: Context, weeks: Map<String, List<Expense>>) {
        val json = JSONObject()
        for ((key, entries) in weeks) {
            val rows = JSONArray()
            for (entry in entries) rows.put(JSONObject().put("id", entry.id).put("day", entry.day).put("project", entry.project).put("category", entry.category).put("amount", entry.amount).put("image", entry.image))
            json.put(key, rows)
        }
        DataFiles.writeText(ctx, FILE_NAME, json.toString())
    }
}

fun receiptsDir(ctx: Context): File { val d = File(ctx.filesDir, "receipts"); d.mkdirs(); return d }

fun downscaleReceipt(file: File) {
    try {
        val bounds = BitmapFactory.Options(); bounds.inJustDecodeBounds = true; BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1; while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
        val opts = BitmapFactory.Options(); opts.inSampleSize = sample
        var bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return
        val orientation = ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val deg = when (orientation) { ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f }
        if (deg != 0f) { val m = Matrix(); m.postRotate(deg); bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true) }
        val scale = 1600f / maxOf(bmp.width, bmp.height)
        if (scale < 1f) { bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) }
        file.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 80, out) }
    } catch (e: Exception) {}
}

fun decodeSampled(file: File, sample: Int): ImageBitmap? {
    val o = BitmapFactory.Options(); o.inSampleSize = sample
    return BitmapFactory.decodeFile(file.absolutePath, o)?.asImageBitmap()
}

private val ExpenseDraftSaver = Saver<Expense?, String>(
    save = { entry -> entry?.let { JSONObject().put("id", it.id).put("day", it.day).put("project", it.project).put("category", it.category).put("amount", it.amount).put("image", it.image).toString() }.orEmpty() },
    restore = { value -> runCatching { val item = JSONObject(value); Expense(item.getString("id"), item.getInt("day"), item.getString("project"), item.getString("category"), item.getDouble("amount"), item.getString("image")) }.getOrNull() }
)

@Composable
fun Thumb(file: File) {
    var big by remember { mutableStateOf(false) }
    val small = remember(file.path, file.lastModified()) { decodeSampled(file, 4) }
    if (small != null) Image(small, "Fişi büyüt", Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).clickable { big = true }, contentScale = ContentScale.Crop)
    if (big) {
        val large = remember(file.path, file.lastModified()) { decodeSampled(file, 2) }
        AdmSheet("Fiş görüntüsü", { big = false }) {
            if (large != null) Image(large, "Fiş", Modifier.fillMaxWidth().heightIn(max = 520.dp), contentScale = ContentScale.Fit)
            else AdmEmpty("Görsel açılamadı", "Bu fişin görüntü dosyası bulunamadı.", Icons.Default.BrokenImage)
        }
    }
}

@Composable
fun ExpenseCard(e: Expense, projects: List<String>, cats: List<String>, onChange: (Expense) -> Unit, onCamera: () -> Unit, onGallery: () -> Unit, onFiles: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    var amountText by rememberSaveable(e.id) { mutableStateOf(if (e.amount == 0.0) "" else fmt(e.amount)) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Picker("Proje", e.project, (projects + e.project).filter { it.isNotBlank() }.distinct(), { onChange(e.copy(project = it)) }, Modifier.fillMaxWidth())
        Picker("Kategori", e.category, (cats + e.category).filter { it.isNotBlank() }.distinct(), { onChange(e.copy(category = it)) }, Modifier.fillMaxWidth())
        AdmField("Tutar (€)", amountText, { value ->
            val clean = value.replace(',', '.')
            if (clean.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                amountText = value
                onChange(e.copy(amount = clean.toDoubleOrNull() ?: 0.0))
            }
        }, icon = Icons.Default.Euro, keyboardType = KeyboardType.Decimal, placeholder = "0,00")
        AdmSection("Fiş fotoğrafı", Icons.Default.AddPhotoAlternate)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdmAction("Çek", onCamera, Modifier.weight(1f), Icons.Default.PhotoCamera, primary = false)
            AdmAction("Galeri", onGallery, Modifier.weight(1f), Icons.Default.PhotoLibrary, primary = false)
            AdmAction("Dosya", onFiles, Modifier.weight(1f), Icons.Default.FolderOpen, primary = false)
        }
        if (e.image.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Thumb(File(receiptsDir(ctx), e.image))
                Text("Görüntüyü büyütmek için dokun.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ExpensesSection(state: AppState, key: String, day: Int, onUpdated: () -> Unit = {}) {
    val ctx = LocalContext.current
    var items by remember(key, day) { mutableStateOf(ExpenseStore.load(ctx)[key].orEmpty().filter { it.day == day }) }
    var draft by rememberSaveable(key, day, stateSaver = ExpenseDraftSaver) { mutableStateOf<Expense?>(null) }
    var confirmDelete by remember { mutableStateOf<Expense?>(null) }
    var pendingFile by rememberSaveable { mutableStateOf("") }
    var pendingId by rememberSaveable { mutableStateOf("") }
    val projects = orderedProjectLabels(state, state.projects.map { "${it.code} - ${it.name}" })
    val cats = state.categories

    fun update(list: List<Expense>): Boolean {
        return try {
            DataFiles.withLock {
                val all = LinkedHashMap(ExpenseStore.load(ctx))
                all[key] = (all[key].orEmpty().filter { it.day != day } + list).sortedBy { it.day }
                ExpenseStore.save(ctx, all)
                items = list
            }
            onUpdated(); true
        } catch (e: Exception) {
            Toast.makeText(ctx, "Gider kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show(); false
        }
    }
    fun attachImage(name: String) {
        if (draft?.id == pendingId) draft = draft?.copy(image = name)
        else if (items.any { it.id == pendingId }) update(items.map { if (it.id == pendingId) it.copy(image = name) else it })
        pendingId = ""
    }
    fun pendingImage(name: String): File = File(File(ctx.cacheDir, "pending_receipts").apply { mkdirs() }, name)
    fun finishImage(name: String, pending: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(pending.path, bounds)
        check(bounds.outWidth > 0) { "Lütfen bir fotoğraf veya görsel dosyası seçin." }
        downscaleReceipt(pending)
        DataFiles.write(ctx, "receipts/$name") { output -> pending.inputStream().use { it.copyTo(output) } }
        pending.delete()
        attachImage(name)
    }
    fun importImage(uri: android.net.Uri) {
        val name = "r_${UUID.randomUUID()}.jpg"
        val pending = pendingImage(name)
        try {
            val input = ctx.contentResolver.openInputStream(uri) ?: error("Dosya okunamadı")
            input.use { source -> pending.outputStream().use { source.copyTo(it) } }
            finishImage(name, pending)
        } catch (e: Exception) {
            pending.delete()
            Toast.makeText(ctx, e.message ?: "Görsel alınamadı.", Toast.LENGTH_LONG).show()
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val name = pendingFile
        if (name.isNotEmpty()) {
            val pending = pendingImage(name)
            if (ok) {
                try { finishImage(name, pending) }
                catch (e: Exception) { pending.delete(); Toast.makeText(ctx, "Fotoğraf kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show() }
            } else pending.delete()
        }
        pendingFile = ""
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { if (it != null) importImage(it) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { if (it != null) importImage(it) }
    fun takePhoto() {
        try {
            val name = "r_${UUID.randomUUID()}.jpg"; val pending = pendingImage(name); pending.createNewFile()
            pendingId = draft?.id.orEmpty(); pendingFile = name
            camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", pending))
        } catch (e: Exception) { Toast.makeText(ctx, "Kamera açılamadı: ${e.message}", Toast.LENGTH_LONG).show() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.isEmpty()) Text("Bu güne ait fiş yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        items.forEach { expense ->
            androidx.compose.runtime.key(expense.id) {
                AdmListRow(expense.category, expense.project, Icons.Default.ReceiptLong,
                    trailing = { Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(money(expense.amount), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        Icon(Icons.Default.ChevronRight, "Fişi düzenle", Modifier.size(20.dp))
                    } }, onClick = { draft = expense })
            }
        }
        if (items.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Günlük gider", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(money(items.sumOf { it.amount }), fontWeight = FontWeight.Bold)
        }
        AdmAction("Fiş ekle", { draft = Expense(UUID.randomUUID().toString(), day, projects.first(), cats.first(), 0.0, "") },
            icon = Icons.Default.Add, primary = false, enabled = projects.isNotEmpty() && cats.isNotEmpty())
        if (cats.isEmpty()) Text("Ayarlar’dan bir gider kategorisi ekleyin.", style = MaterialTheme.typography.bodySmall)
    }
    draft?.let { expense ->
        val exists = items.any { it.id == expense.id }
        AdmSheet(if (exists) "Fişi düzenle" else "Fiş ekle", { draft = null }, dayTr.getOrElse(day) { "Gider" }) {
            ExpenseCard(expense, projects, cats, { draft = it }, { takePhoto() },
                { pendingId = expense.id; gallery.launch("image/*") },
                { pendingId = expense.id; files.launch("*/*") }, { confirmDelete = expense })
            AdmAction("Kaydet", {
                if (update(if (exists) items.map { if (it.id == expense.id) expense else it } else items + expense)) draft = null
            }, icon = Icons.Default.Check, enabled = expense.project.isNotBlank() && expense.category.isNotBlank() && expense.amount >= 0.0 && expense.amount.isFinite())
            if (exists) TextButton(onClick = { confirmDelete = expense }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp)); Text("Fişi sil", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    confirmDelete?.let { expense ->
        AdmConfirm("Fiş silinsin mi?", "${expense.category} · ${money(expense.amount)} gideri ve bağlı fotoğrafı silinecek.", "Sil", {
            DataFiles.withLock {
                if (update(items.filterNot { it.id == expense.id })) {
                    if (expense.image.isNotBlank()) File(receiptsDir(ctx), expense.image).delete()
                    BackupManager.dataChanged(ctx)
                    draft = null; confirmDelete = null
                }
            }
        }, { confirmDelete = null }, destructive = true)
    }
}
