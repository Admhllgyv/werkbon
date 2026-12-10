package com.admtechnics.werkbon

import android.content.Context
import android.content.ContextWrapper
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal data class BackupEntry(val path: String, val size: Long, val sha256: String)
internal data class PreparedRestore(val directory: File, val paths: List<String>, val legacy: Boolean, val createdAt: Long, val warning: String)

/** A versioned, independently restorable archive. Nothing in backups/ is recursively included. */
internal object BackupArchive {
    const val FORMAT = "adm-technics-backup"
    const val MAX_ARCHIVE_BYTES = 1024L * 1024 * 1024
    const val MAX_FILE_BYTES = 128L * 1024 * 1024
    const val MAX_JSON_BYTES = 16L * 1024 * 1024
    private const val MAX_ENTRIES = 20_000
    private val requiredJsonFiles = listOf("werkbon_data.json", "werkbon_weeks.json", "werkbon_expenses.json", "werkbon_documents.json")
    val jsonFiles = requiredJsonFiles + TeamCorrectionSync.FILE + TeamReceiptCorrection.FILE + BillitInvoiceJournal.FILE + ProjectActivity.FILE + TeamLocalWorkAuthority.FILE + TeamWorkInbox.FILE + TeamHistoryDismissals.FILE
    private val directories = setOf("receipts", "proforma_pdfs", "documents", "pdfs", "logos")

    fun allowed(path: String, logo: String = ""): Boolean {
        if (path.isBlank() || path.length > 300 || path.startsWith('/') || path.contains('\\') || path.contains(':') || path.any { it.code < 32 }) return false
        val parts = path.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." || it.startsWith('.') } || parts.size > 6) return false
        if (parts.size == 1) return path in jsonFiles || path.endsWith(".pdf", true) ||
            (path == logo && path.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp")) ||
            Regex("(?:company_logo|logo)[A-Za-z0-9_.-]*\\.(?:png|jpg|jpeg|webp)", RegexOption.IGNORE_CASE).matches(path)
        return parts.first() in directories && !parts.last().endsWith(".tmp") && !parts.last().endsWith(".bak") && !parts.last().endsWith(".new")
    }

    fun sha256(file: File): String = file.inputStream().use { digest(it) }
    fun warnings(file: File): String = ZipFile(file).use { zip ->
        val manifest = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).use { it.readBytesLimited(MAX_JSON_BYTES) }.toString(Charsets.UTF_8))
        val list = manifest.optJSONArray("warnings") ?: JSONArray()
        (0 until list.length()).joinToString(" ") { list.getString(it) }
    }

    /** A crash can occur after a data commit but before the revision marker; compare actual bytes too. */
    fun matchesCurrent(ctx: Context, archive: File): Boolean {
        val stage = File(ctx.filesDir, "backup_work/check-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            DataFiles.withLock { stageSnapshot(ctx, stage) }
            validateData(ContextAt(ctx, stage))
            val files = stage.walkTopDown().filter { it.isFile }.associateBy { stage.toPath().relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
            return ZipFile(archive).use { zip ->
                val manifest = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).use { it.readBytesLimited(MAX_JSON_BYTES) }.toString(Charsets.UTF_8))
                val entries = manifest.getJSONArray("files")
                entries.length() == files.size && (0 until entries.length()).all { i ->
                    val entry = entries.getJSONObject(i); val file = files[entry.getString("path")]
                    file != null && file.length() == entry.getLong("size") && sha256(file) == entry.getString("sha256")
                }
            }
        } finally { stage.deleteRecursively() }
    }
    private fun digest(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun copyLimited(input: InputStream, target: File, limit: Long): Long {
        check(target.parentFile?.mkdirs() == true || target.parentFile?.isDirectory == true)
        var total = 0L
        FileOutputStream(target).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                total += n
                check(total <= limit) { "Yedek dosyası izin verilen boyutu aşıyor." }
                output.write(buffer, 0, n)
            }
            output.flush(); output.fd.sync()
        }
        return total
    }

    /** The caller holds DataFiles.withLock; copies only managed app data, never settings/work DBs. */
    private fun stageSnapshot(ctx: Context, stage: File): Pair<String, List<String>> {
        val root = ctx.filesDir.canonicalFile
        val rawData = DataFiles.readText(ctx, "werkbon_data.json") ?: error("Henüz kaydedilmiş uygulama verisi yok.")
        val data = JSONObject(rawData)
        val originalLogo = data.optString("compLogoPath")
        var logo = ""
        val warnings = mutableListOf<String>()
        if (originalLogo.isNotBlank()) {
            val file = File(originalLogo).canonicalFile
            if (file.isFile && file.toPath().startsWith(root.toPath())) {
                logo = root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                check(allowed(logo, logo)) { "Firma logosunun dosya yolu desteklenmiyor." }
            } else warnings.add("Firma logosunun dosyası bulunamadı.")
        }
        for (name in jsonFiles) {
            val text = DataFiles.readText(ctx, name) ?: when(name) {
                "werkbon_documents.json" -> "{\"version\":1,\"documents\":[]}"
                ProjectActivity.FILE -> "{\"version\":1,\"labels\":{}}"
                else -> "{}"
            }
            check(text.toByteArray().size <= MAX_JSON_BYTES) { "$name çok büyük." }
            JSONObject(text)
            val target = File(stage, name)
            target.writeText(text)
        }
        for (source in managedFiles(ctx, logo)) {
            val relative = root.toPath().relativize(source.toPath()).toString().replace(File.separatorChar, '/')
            if (relative in jsonFiles) continue
            check(source.length() <= MAX_FILE_BYTES) { "$relative tek dosya boyut sınırını aşıyor." }
            val destination = File(stage, relative)
            destination.parentFile?.mkdirs()
            // App writers replace files atomically, so hard links provide a fast immutable snapshot.
            // A normal copy is used on file systems which do not support hard links.
            try { Files.createLink(destination.toPath(), source.toPath()) }
            catch (_: Exception) { source.inputStream().use { copyLimited(it, destination, MAX_FILE_BYTES) } }
        }
        val expenses = JSONObject(File(stage, "werkbon_expenses.json").readText())
        for (key in expenses.keys()) {
            val list = expenses.getJSONArray(key)
            for (i in 0 until list.length()) {
                val image = list.getJSONObject(i).optString("image")
                if (image.isNotBlank() && (!allowed("receipts/$image") || !File(stage, "receipts/$image").isFile)) warnings.add("Bazı eski fiş kayıtlarının görselleri mevcut değil.")
            }
        }
        val snapshotContext = ContextAt(ctx, stage)
        if (DocumentStore.load(snapshotContext).any { DocumentStore.file(snapshotContext, it) == null }) {
            warnings.add("Bazı belge geçmişi kayıtlarının PDF aslı eksik veya bozulmuş. Geçmiş kaydı korunur; eksik PDF yeniden oluşturulmaz.")
        }
        return logo to warnings.distinct()
    }

    fun managedFiles(ctx: Context, logo: String = ""): List<File> {
        val root = ctx.filesDir.canonicalFile
        return root.walkTopDown().onEnter { dir ->
            dir == root || root.toPath().relativize(dir.toPath()).toString().substringBefore(File.separatorChar) in directories
        }.filter { file ->
            file.isFile && !Files.isSymbolicLink(file.toPath()) && file.canonicalFile.toPath().startsWith(root.toPath()) &&
                allowed(root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/'), logo)
        }.toList().sortedBy { it.path }
    }

    fun create(ctx: Context, destination: File, reason: String, revision: Long): File {
        val work = File(ctx.filesDir, "backup_work/${UUID.randomUUID()}")
        check(work.mkdirs()) { "Yedek hazırlama klasörü oluşturulamadı." }
        val payload = File(work, "payload").apply { mkdirs() }
        try {
            val (logo, warnings) = DataFiles.withLock { stageSnapshot(ctx, payload) }
            validateData(ContextAt(ctx, payload))
            val entries = payload.walkTopDown().filter { it.isFile }.map { file ->
                val path = payload.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                BackupEntry(path, file.length(), sha256(file))
            }.sortedBy { it.path }.toList()
            check(entries.size <= MAX_ENTRIES && entries.sumOf { it.size } <= MAX_ARCHIVE_BYTES) { "Yedek kapsamı 1 GB sınırını aşıyor; dosyalar eksiltilmeden işlem durduruldu." }
            val manifest = JSONObject().put("format", FORMAT).put("version", 1).put("createdAt", System.currentTimeMillis())
                .put("appVersion", BuildConfig.VERSION_NAME).put("revision", revision).put("reason", reason).put("logoPath", logo)
                .put("warnings", JSONArray(warnings)).put("files", JSONArray().also { a -> entries.forEach { a.put(JSONObject().put("path", it.path).put("size", it.size).put("sha256", it.sha256)) } })
            val temporary = File(destination.parentFile, destination.name + ".partial")
            destination.parentFile?.mkdirs()
            try {
                FileOutputStream(temporary).use { stream ->
                    ZipOutputStream(stream.buffered()).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.toString().toByteArray()); zip.closeEntry()
                    for (entry in entries) {
                        zip.putNextEntry(ZipEntry("payload/${entry.path}"))
                        File(payload, entry.path).inputStream().use { it.copyTo(zip, 64 * 1024) }
                        zip.closeEntry()
                    }
                    zip.finish(); zip.flush(); stream.fd.sync()
                    }
                }
                // Verify actual ZIP bytes before advertising or rotating a successful snapshot.
                check(temporary.length() in 1..MAX_ARCHIVE_BYTES) { "Sıkıştırılmış yedek 1 GB sınırını aşıyor; önceki yedekler korunuyor." }
                val verified = File(work, "verified").apply { mkdirs() }
                prepareZip(ctx, temporary, verified)
                check(temporary.renameTo(destination)) { "Doğrulanan yedek son adına taşınamadı." }
            } finally { temporary.delete() }
            return destination
        } finally { work.deleteRecursively() }
    }

    fun validateData(ctx: Context) {
        check(DataFiles.readText(ctx, "werkbon_data.json") != null) { "Yedekte ana uygulama verisi yok." }
        Store.load(ctx)
        WeekStore.load(ctx)
        ExpenseStore.load(ctx)
        DocumentStore.load(ctx)
        TeamCorrectionSync.validate(ctx)
        TeamLocalWorkAuthority.validate(ctx)
        TeamWorkInbox.validate(ctx)
        TeamHistoryDismissals.validate(ctx)
        TeamReceiptCorrection.validate(ctx)
        BillitInvoiceJournal.read(ctx)
        ProjectActivity.load(ctx)
    }

    fun prepare(ctx: Context, input: File, stage: File): PreparedRestore {
        check(input.isFile && input.length() in 1..MAX_ARCHIVE_BYTES) { "Yedek boş, okunamıyor veya çok büyük." }
        val header = input.inputStream().use { stream -> ByteArray(4).also { stream.read(it) } }
        return if (header[0] == 0x50.toByte() && header[1] == 0x4b.toByte()) prepareZip(ctx, input, stage)
        else prepareLegacy(ctx, input, stage)
    }

    private fun prepareZip(ctx: Context, input: File, stage: File): PreparedRestore {
        val payload = File(stage, "payload").apply { mkdirs() }
        ZipFile(input).use { zip ->
            val all = zip.entries().toList()
            check(all.size in 2..MAX_ENTRIES + 1 && all.map { it.name }.toSet().size == all.size) { "Yedekte yinelenen veya fazla dosya var." }
            val manifestEntry = zip.getEntry("manifest.json") ?: error("Yedek manifesti bulunamadı.")
            check(manifestEntry.size in 1..MAX_JSON_BYTES) { "Manifest boyutu geçersiz." }
            val manifestText = zip.getInputStream(manifestEntry).use { it.readBytesLimited(MAX_JSON_BYTES) }.toString(Charsets.UTF_8)
            val manifest = JSONObject(manifestText)
            check(manifest.getString("format") == FORMAT && manifest.getInt("version") == 1) { "Bu yedek biçimi desteklenmiyor." }
            val logo = manifest.optString("logoPath")
            check(logo.isBlank() || allowed(logo, logo)) { "Geçersiz logo yolu." }
            val list = manifest.getJSONArray("files")
            check(list.length() in 1..MAX_ENTRIES) { "Yedek dosya listesi geçersiz." }
            val paths = mutableSetOf<String>()
            var total = 0L
            for (i in 0 until list.length()) {
                val record = list.getJSONObject(i)
                val path = record.getString("path")
                check(allowed(path, logo) && paths.add(path)) { "Yedekte izin verilmeyen veya yinelenen yol: $path" }
                val expectedSize = record.getLong("size")
                val limit = if (path in jsonFiles) MAX_JSON_BYTES else MAX_FILE_BYTES
                check(expectedSize in 0..limit) { "Yedekte dosya boyutu geçersiz: $path" }
                total += expectedSize
                check(total <= MAX_ARCHIVE_BYTES) { "Açılmış yedek 1 GB sınırını aşıyor." }
                val hash = record.getString("sha256")
                check(Regex("[0-9a-f]{64}").matches(hash)) { "Yedek doğrulama özeti geçersiz." }
                val entry = zip.getEntry("payload/$path") ?: error("Yedek dosyası eksik: $path")
                check(!entry.isDirectory && entry.size == expectedSize) { "Yedek dosya boyutu eşleşmiyor: $path" }
                val target = File(payload, path).canonicalFile
                check(target.toPath().startsWith(payload.canonicalFile.toPath())) { "Yedek yolu klasör dışına çıkıyor." }
                val copied = zip.getInputStream(entry).use { copyLimited(it, target, minOf(limit, expectedSize)) }
                check(copied == expectedSize && sha256(target) == hash) { "Yedek bozulmuş: $path" }
            }
            check(all.size == paths.size + 1 && all.all { it.name == "manifest.json" || (it.name.startsWith("payload/") && it.name.removePrefix("payload/") in paths) }) { "Manifest dışında dosya bulundu." }
            check(requiredJsonFiles.all { it in paths }) { "Tam ZIP yedeğinde dört veri dosyası da bulunmalı." }
            val app = JSONObject(File(payload, "werkbon_data.json").readText())
            app.put("compLogoPath", if (logo.isNotBlank() && File(payload, logo).isFile) File(ctx.filesDir, logo).absolutePath else "")
            durableText(File(payload, "werkbon_data.json"), app.toString())
            validateData(ContextAt(ctx, payload))
            val warnings = manifest.optJSONArray("warnings") ?: JSONArray()
            return PreparedRestore(stage, paths.sorted(), false, manifest.getLong("createdAt"), (0 until warnings.length()).joinToString(" ") { warnings.getString(it) })
        }
    }

    private fun prepareLegacy(ctx: Context, input: File, stage: File): PreparedRestore {
        check(input.length() <= MAX_JSON_BYTES) { "Eski JSON yedeği çok büyük." }
        val root = JSONObject(input.readText())
        val mapping = mapOf("werkbon_data" to "werkbon_data.json", "werkbon_weeks" to "werkbon_weeks.json", "werkbon_expenses" to "werkbon_expenses.json")
        check(root.keys().asSequence().all { it in mapping } && mapping.keys.any { root.has(it) }) { "Geçerli bir Werkbon JSON yedeği değil." }
        val payload = File(stage, "payload").apply { mkdirs() }
        val restored = mutableListOf<String>()
        DataFiles.withLock {
            for (name in jsonFiles) DataFiles.readText(ctx, name)?.let { File(payload, name).writeText(it) }
        }
        for ((key, file) in mapping) if (root.has(key)) {
            val objectValue = root.getJSONObject(key)
            if (key == "werkbon_data") {
                val oldLogo = objectValue.optString("compLogoPath")
                val rootDir = ctx.filesDir.canonicalFile
                val direct = File(oldLogo).canonicalFile.takeIf { it.toPath().startsWith(rootDir.toPath()) }
                val candidate = direct ?: File(rootDir, File(oldLogo).name)
                val relative = rootDir.toPath().relativize(candidate.toPath()).toString().replace(File.separatorChar, '/')
                objectValue.put("compLogoPath", if (oldLogo.isNotBlank() && candidate.isFile && allowed(relative, relative)) candidate.absolutePath else "")
            }
            durableText(File(payload, file), objectValue.toString()); restored.add(file)
        }
        validateData(ContextAt(ctx, payload))
        return PreparedRestore(stage, restored, true, input.lastModified(), "Eski JSON biçimi: fotoğraf ve PDF dosyaları içermez. Telefondaki mevcut dosyalar korunur.")
    }

    private fun InputStream.readBytesLimited(limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192); var total = 0L
        while(true) { val n = read(buffer); if(n < 0) break; total += n; check(total <= limit) { "Manifest çok büyük." }; out.write(buffer,0,n) }
        return out.toByteArray()
    }

    private fun durableText(file: File, value: String) {
        FileOutputStream(file).use { out -> out.write(value.toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync() }
    }

    private class ContextAt(base: Context, private val directory: File): ContextWrapper(base) {
        override fun getFilesDir(): File = directory
    }
}
