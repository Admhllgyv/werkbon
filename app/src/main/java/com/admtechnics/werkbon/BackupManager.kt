package com.admtechnics.werkbon

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class BackupStatus(
    val lastLocalAt: Long = 0, val lastExternalAt: Long = 0, val lastFileName: String = "",
    val externalName: String = "", val externalConfigured: Boolean = false,
    val localError: String = "", val externalError: String = "", val warning: String = "",
    val pendingChanges: Boolean = true, val localCount: Int = 0, val running: Boolean = false
)
data class BackupPreview(val createdAt: Long, val fileCount: Int, val legacy: Boolean, val warning: String)

object BackupManager {
    private const val PREFS = "werkbon_backup_status_v1"
    private const val PERIODIC_WORK = "werkbon-full-backup-periodic-v1"
    private const val CHANGED_WORK = "werkbon-full-backup-change-v1"
    private const val URGENT_WORK = "werkbon-full-backup-urgent-v1"
    // New persisted agreement and archive fields require a pre-upgrade snapshot even
    // for installations that already made the original 2.1 migration backup.
    private const val PRE_UPGRADE_BACKUP_VERSION = 25
    private const val MAX_LOCAL_COUNT = 20
    private const val MAX_LOCAL_BYTES = 750L * 1024 * 1024
    private val operationLock = ReentrantLock(true)
    private val flows = ConcurrentHashMap<String, MutableStateFlow<BackupStatus>>()
    private val started = ConcurrentHashMap.newKeySet<String>()
    private val active = ConcurrentHashMap.newKeySet<String>()
    private fun key(ctx: Context) = ctx.filesDir.absolutePath
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun directory(ctx: Context) = File(ctx.filesDir, "backups").apply { mkdirs() }

    fun status(ctx: Context): BackupStatus {
        val p = prefs(ctx)
        return BackupStatus(p.getLong("last_local_at", 0), p.getLong("last_external_at", 0), p.getString("last_file", "").orEmpty(),
            p.getString("external_name", "").orEmpty(), p.getString("external_uri", "").orEmpty().isNotBlank(),
            p.getString("local_error", "").orEmpty(), p.getString("external_error", "").orEmpty(), p.getString("warning", "").orEmpty(),
            p.getLong("revision", 0) > p.getLong("local_revision", -1), p.getInt("local_count", 0), key(ctx) in active)
    }
    fun observe(ctx: Context): StateFlow<BackupStatus> = flows.getOrPut(key(ctx)) { MutableStateFlow(status(ctx)) }
    private fun publish(ctx: Context) { flows[key(ctx)]?.value = status(ctx) }
    private fun setLocalError(ctx: Context, message: String) { prefs(ctx).edit().putString("local_error", message.take(500)).commit(); publish(ctx) }

    /** Call on Dispatchers.IO before any store is loaded or migrated. */
    fun initialize(ctx: Context) {
        recoverInterruptedRestore(ctx)
        active.remove(key(ctx)); publish(ctx)
        try {
            if (File(ctx.filesDir, "werkbon_data.json").exists() || File(ctx.filesDir, "werkbon_data.json.bak").exists()) {
                validateCurrentData(ctx)
                if (prefs(ctx).getInt("initialized_version", 0) < PRE_UPGRADE_BACKUP_VERSION) {
                    createBackup(ctx, isAuto = false, reason = "2.5 güncellemesi öncesi")
                    check(prefs(ctx).edit().putInt("initialized_version", PRE_UPGRADE_BACKUP_VERSION).commit()) { "Yedekleme ayarı kaydedilemedi." }
                }
            }
        } catch (e: Exception) {
            setLocalError(ctx, e.message ?: "Başlangıç verileri okunamadı.")
            throw e
        } finally {
            started.add(key(ctx))
            schedulePeriodic(ctx)
        }
    }
    fun validateCurrentData(ctx: Context) = DataFiles.withLock { BackupArchive.validateData(ctx) }

    /** Every successful atomic data/file write bumps a persistent revision. No snapshot recursion. */
    fun dataChanged(ctx: Context) {
        DataFiles.withLock {
            val p = prefs(ctx)
            if (!p.edit().putLong("revision", p.getLong("revision", 0) + 1).commit()) {
                // The data write already succeeded. Surface a backup error, never report that the record was lost.
                setLocalError(ctx, "Kayıt saklandı; yedekleme değişiklik işareti diske yazılamadı.")
            }
        }
        publish(ctx)
        if (key(ctx) in started) enqueue(ctx, CHANGED_WORK, 10, ExistingWorkPolicy.REPLACE)
    }
    fun onAppOpened(ctx: Context) { if (key(ctx) in started) enqueue(ctx, URGENT_WORK, 0, ExistingWorkPolicy.KEEP) }
    fun onAppBackgrounded(ctx: Context) { if (key(ctx) in started) enqueue(ctx, URGENT_WORK, 0, ExistingWorkPolicy.KEEP) }
    fun autoBackupIfNeeded(ctx: Context) = onAppOpened(ctx)

    private fun schedulePeriodic(ctx: Context) {
        try {
            val request = PeriodicWorkRequestBuilder<BackupWorker>(15, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(ctx.applicationContext).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (e: Exception) { setLocalError(ctx, "Arka plan görevi başlatılamadı: ${e.message.orEmpty()}") }
    }
    private fun enqueue(ctx: Context, name: String, delaySeconds: Long, policy: ExistingWorkPolicy) {
        try {
            val request = OneTimeWorkRequestBuilder<BackupWorker>().setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(ctx.applicationContext).enqueueUniqueWork(name, policy, request)
        } catch (e: Exception) { setLocalError(ctx, "Otomatik yedek kuyruğa alınamadı: ${e.message.orEmpty()}") }
    }

    fun localBackups(ctx: Context): List<File> = directory(ctx).listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith("Werkbon_") && it.extension.equals("zip", true) }
        .sortedByDescending { it.lastModified() }

    /** Existing 1.x/2.0 internal JSON backups remain reachable even if the primary file is corrupt. */
    fun availableBackups(ctx: Context): List<File> = (localBackups(ctx) + ctx.filesDir.listFiles().orEmpty()
        .filter { it.isFile && (it.name == "auto_backup.json" || (it.name.startsWith("Werkbon_Backup_") && it.extension == "json")) })
        .sortedByDescending { it.lastModified() }

    /** IO-only. Automatic calls reuse an unchanged verified snapshot, then retry the external copy. */
    fun createBackup(ctx: Context, isAuto: Boolean = false, reason: String = if (isAuto) "Otomatik" else "Elle"): File = operationLock.withLock {
        active.add(key(ctx)); publish(ctx)
        try {
            val p = prefs(ctx)
            val revision = p.getLong("revision", 0)
            val previous = File(directory(ctx), p.getString("last_file", "").orEmpty())
            val reusable = isAuto && p.getLong("local_revision", -1) == revision && previous.isFile &&
                BackupArchive.sha256(previous) == p.getString("last_hash", "") && BackupArchive.matchesCurrent(ctx, previous)
            val file = if (reusable) previous else {
                val name = "Werkbon_${SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date())}_${UUID.randomUUID().toString().take(6)}.zip"
                val result = BackupArchive.create(ctx, File(directory(ctx), name), reason, revision)
                p.edit().putLong("last_local_at", System.currentTimeMillis()).putLong("local_revision", revision)
                    .putString("last_file", result.name).putString("last_hash", BackupArchive.sha256(result)).putString("warning", BackupArchive.warnings(result))
                    .putString("local_error", "").commit()
                rotateLocal(ctx, result)
                result
            }
            p.edit().putString("local_error", "").putInt("local_count", localBackups(ctx).size).commit()
            mirrorIfConfigured(ctx, file)
            publish(ctx)
            file
        } catch (e: Exception) {
            setLocalError(ctx, "Yedek oluşturulamadı: ${e.message.orEmpty()}")
            throw e
        } finally { active.remove(key(ctx)); publish(ctx) }
    }

    private fun rotateLocal(ctx: Context, newest: File) {
        var retainedBytes = 0L
        localBackups(ctx).forEachIndexed { index, file ->
            val keep = file == newest || index < 2 || (index < MAX_LOCAL_COUNT && retainedBytes + file.length() <= MAX_LOCAL_BYTES)
            if (keep) retainedBytes += file.length() else file.delete()
        }
        // Temporary incomplete archives are never offered for restore.
        directory(ctx).listFiles().orEmpty().filter { it.name.endsWith(".partial") && System.currentTimeMillis() - it.lastModified() > 86_400_000 }.forEach { it.delete() }
    }

    fun configureExternal(ctx: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        ctx.contentResolver.takePersistableUriPermission(uri, flags)
        val folder = DocumentFile.fromTreeUri(ctx, uri) ?: error("Bu konum klasör erişimi sağlamıyor.")
        check(folder.isDirectory && folder.canWrite() && folder.canRead()) { "Klasör okunamıyor veya yazma izni yok. Başka bir klasör seçin." }
        val old = prefs(ctx).getString("external_uri", "").orEmpty()
        prefs(ctx).edit().putString("external_uri", uri.toString()).putString("external_name", folder.name ?: "Seçilen klasör")
            .putLong("last_external_at", 0).putString("external_hash", "").remove("external_file_uri").putString("external_error", "").commit()
        if (old.isNotBlank() && old != uri.toString()) runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags) }
        publish(ctx)
        onAppOpened(ctx)
    }
    fun removeExternal(ctx: Context) {
        val uri = prefs(ctx).getString("external_uri", "").orEmpty()
        prefs(ctx).edit().remove("external_uri").remove("external_name").remove("external_hash").remove("external_file_uri").remove("last_external_at").remove("external_error").commit()
        if (uri.isNotBlank()) runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        publish(ctx)
    }

    private fun mirrorIfConfigured(ctx: Context, source: File) {
        val p = prefs(ctx); val selected = p.getString("external_uri", "").orEmpty()
        if (selected.isBlank()) return
        var created: DocumentFile? = null
        try {
            val checksum = BackupArchive.sha256(source)
            val root = DocumentFile.fromTreeUri(ctx, Uri.parse(selected)) ?: error("Yedek klasörüne erişilemiyor.")
            check(root.isDirectory && root.canWrite() && root.canRead()) { "Dış klasör izni veya bağlantısı kayboldu. Klasörü yeniden seçin." }
            val lastUri = p.getString("external_file_uri", "").orEmpty()
            if (checksum == p.getString("external_hash", "") && lastUri.isNotBlank()) {
                val previous = DocumentFile.fromSingleUri(ctx, Uri.parse(lastUri))
                if (previous != null && previous.exists() && previous.isFile && previous.canRead() && previous.length() == source.length()) {
                    p.edit().putString("external_error", "").commit()
                    publish(ctx)
                    return
                }
            }
            val folder = root.findFile("ADM_Technics_Yedekler") ?: root.createDirectory("ADM_Technics_Yedekler") ?: error("Dış yedek klasörü oluşturulamadı.")
            check(folder.isDirectory) { "Yedek klasörü yerine dosya bulundu." }
            // New name every time: a previous verified external snapshot is never overwritten.
            created = folder.createFile("application/zip", source.name) ?: error("Dış yedek dosyası oluşturulamadı.")
            writeAndVerify(ctx, source, created!!.uri)
            p.edit().putLong("last_external_at", System.currentTimeMillis()).putString("external_hash", checksum)
                .putString("external_file_uri", created!!.uri.toString()).putString("external_error", "").commit()
            val completedUri = created!!.uri
            created = null // A retention failure must never delete the newly verified copy.
            runCatching { folder.listFiles().filter { it.isFile && it.name.orEmpty().startsWith("Werkbon_") && it.name.orEmpty().endsWith(".zip") }
                .sortedByDescending { it.lastModified() }.drop(30).filter { it.uri != completedUri }.forEach { it.delete() } }
        } catch (e: Exception) {
            created?.let { runCatching { it.delete() } }
            p.edit().putString("external_error", "Dış kopya tamamlanmadı: ${e.message.orEmpty()} Telefonda doğrulanan yedek korunuyor.").commit()
        }
        publish(ctx)
    }

    fun writeAndVerify(ctx: Context, source: File, target: Uri) {
        ctx.contentResolver.openOutputStream(target, "w")?.use { out -> source.inputStream().use { it.copyTo(out, 64 * 1024) }; out.flush() }
            ?: error("Hedef dosya yazılamadı.")
        val temp = File(ctx.cacheDir, "backup_verify_${UUID.randomUUID()}")
        try {
            ctx.contentResolver.openInputStream(target)?.use { BackupArchive.copyLimited(it, temp, BackupArchive.MAX_ARCHIVE_BYTES) }
                ?: error("Yazılan dosya geri okunamadı; başarı doğrulanamadı.")
            check(temp.length() == source.length() && BackupArchive.sha256(temp) == BackupArchive.sha256(source)) { "Dış kopya doğrulaması başarısız." }
        } finally { temp.delete() }
    }

    fun importFile(ctx: Context, uri: Uri): File {
        val file = File(ctx.cacheDir, "backup_import_${UUID.randomUUID()}.bin")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { BackupArchive.copyLimited(it, file, BackupArchive.MAX_ARCHIVE_BYTES) } ?: error("Seçilen yedek açılamadı.")
            return file
        } catch (e: Exception) { file.delete(); throw e }
    }
    fun inspectBackup(ctx: Context, file: File): BackupPreview = operationLock.withLock {
        val stage = File(ctx.filesDir, "backup_inspect/${UUID.randomUUID()}").apply { mkdirs() }
        try { val prepared = BackupArchive.prepare(ctx, file, stage); BackupPreview(prepared.createdAt, prepared.paths.size, prepared.legacy, prepared.warning) }
        finally { stage.deleteRecursively() }
    }

    /** Staged validation + durable rollback journal. No live file is changed during validation. */
    fun restoreData(ctx: Context, backupFile: File) = operationLock.withLock {
        TeamCorrectionSync.requireInvoiceRestoreSafe(ctx)
        active.add(key(ctx)); publish(ctx)
        val verification = File(ctx.filesDir, "backup_inspect/restore-${UUID.randomUUID()}").apply { mkdirs() }
        val transaction = File(ctx.filesDir, "restore_transaction")
        var ownsTransaction = false
        try {
            // Validate the requested replacement first. An unreadable old journal must not prevent
            // explicit recovery from a good backup; its entire directory is preserved intact.
            val incoming = BackupArchive.prepare(ctx, backupFile, verification)
            var recoveryWarning = ""
            try { recoverInterruptedRestore(ctx) }
            catch (e: Exception) {
                check(!incoming.legacy) { "Yarım işlemi kurtarmak için dört veri dosyasını içeren tam ZIP yedeği gerekli. Önceki dosyalar korunuyor." }
                DataFiles.withLock {
                    check(transaction.exists()) { "Kurtarma çalışma dosyaları bulunamadı: ${e.message.orEmpty()}" }
                    val quarantined = File(directory(ctx), "recovery_incomplete_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
                    check(transaction.renameTo(quarantined)) { "Önceki kurtarma dosyaları korunamadı; yeni işlem başlatılmadı." }
                }
                recoveryWarning = "Önceki yarım işlemin okunamayan kurtarma dosyaları ayrıca korunmuştur."
            }
            check(transaction.mkdirs()) { "Geri yükleme çalışma klasörü oluşturulamadı." }
            ownsTransaction = true
            check(File(verification, "payload").renameTo(File(transaction, "payload"))) { "Doğrulanan yedek hazırlanamıyor." }
            // A valid current state gets a convenient pre-restore ZIP. Corrupt bytes still go into rollback below.
            runCatching { createBackup(ctx, false, "Geri yükleme öncesi") }
            active.add(key(ctx)); publish(ctx)
            DataFiles.withLock {
                TeamCorrectionSync.requireInvoiceRestoreSafe(ctx)
                // Set the durable barrier before replacing a single byte. On failure it remains safe.
                TeamRestoreGate.pauseBeforeRestore(ctx)
                val current = if (incoming.legacy) emptyList() else currentTransactionFiles(ctx)
                val paths = (incoming.paths + current + incoming.paths.flatMap { listOf(it + ".bak", it + ".new") }.filter { File(ctx.filesDir, it).exists() }).distinct().sorted()
                val records = paths.map { path -> JSONObject().put("path", path).put("existed", File(ctx.filesDir, path).exists()) }
                val journal = JSONObject().put("version", 1).put("phase", "applying").put("files", JSONArray(records))
                atomicJournal(File(transaction, "journal.json"), journal)
                try {
                    for (path in paths) {
                        val live = DataFiles.resolve(ctx, path)
                        val saved = File(transaction, "rollback/$path")
                        if (live.exists()) { saved.parentFile?.mkdirs(); check(live.renameTo(saved)) { "Mevcut dosya korunamadı: $path" } }
                        if (path in incoming.paths) {
                            live.parentFile?.mkdirs()
                            check(File(transaction, "payload/$path").renameTo(live)) { "Yedek dosyası kurulamadı: $path" }
                        }
                    }
                    validateCurrentData(ctx)
                    journal.put("phase", "committed")
                    atomicJournal(File(transaction, "journal.json"), journal)
                } catch (e: Exception) {
                    rollback(ctx, transaction, journal)
                    throw e
                }
            }
            val cleanup = runCatching { preserveRollback(ctx, transaction); check(transaction.deleteRecursively()) }
            val cleanupWarning = if (cleanup.isFailure) "Geri yükleme tamamlandı; önceki dosyaların kurtarma kopyası bir sonraki açılışta düzenlenecek." else ""
            prefs(ctx).edit().putString("warning", listOf(incoming.warning, recoveryWarning, cleanupWarning).filter { it.isNotBlank() }.joinToString(" "))
                .putString("local_error", "").commit()
            dataChanged(ctx)
            onAppOpened(ctx)
        } catch (e: Exception) {
            setLocalError(ctx, "Geri yükleme tamamlanmadı: ${e.message.orEmpty()}")
            if (ownsTransaction && !File(transaction, "journal.json").exists() && !File(transaction, "journal.json.bak").exists()) transaction.deleteRecursively()
            throw e
        } finally { verification.deleteRecursively(); active.remove(key(ctx)); publish(ctx) }
    }

    fun recoverInterruptedRestore(ctx: Context) = operationLock.withLock {
        DataFiles.withLock recovery@{
            val transaction = File(ctx.filesDir, "restore_transaction")
            val journalFile = File(transaction, "journal.json")
            if (!journalFile.exists() && !File(journalFile.path + ".bak").exists()) {
                check(!File(transaction, "rollback").walkTopDown().any { it.isFile }) { "Kurtarma günlüğü eksik; eski dosyalar korunuyor. Tam ZIP yedeğinden kurtarma kullanılabilir." }
                if (transaction.exists()) transaction.deleteRecursively()
                return@recovery
            }
            val journal = JSONObject(AtomicFile(journalFile).openRead().bufferedReader().use { it.readText() })
            check(journal.getInt("version") == 1) { "Geri yükleme kurtarma kaydı tanınmıyor." }
            TeamRestoreGate.pauseBeforeRestore(ctx)
            if (journal.getString("phase") == "committed") preserveRollback(ctx, transaction)
            else {
                check(journal.getString("phase") == "applying") { "Geri yükleme durumu tanınmıyor." }
                rollback(ctx, transaction, journal)
            }
            check(transaction.deleteRecursively()) { "Kurtarma çalışma dosyaları temizlenemedi." }
        }
    }

    private fun transactionAllowed(path: String): Boolean = BackupArchive.allowed(path, path) ||
        listOf(".bak", ".new").any { path.endsWith(it) && BackupArchive.allowed(path.removeSuffix(it), path.removeSuffix(it)) }
    private fun currentTransactionFiles(ctx: Context): List<String> {
        val root = ctx.filesDir.canonicalFile
        val logo = runCatching { JSONObject(DataFiles.readText(ctx, "werkbon_data.json").orEmpty()).optString("compLogoPath") }
            .getOrDefault("").takeIf { it.isNotBlank() }?.let { File(it).canonicalFile }
            ?.takeIf { it.toPath().startsWith(root.toPath()) }?.let { root.toPath().relativize(it.toPath()).toString().replace(File.separatorChar, '/') }.orEmpty()
        return root.walkTopDown().onEnter { it == root || root.toPath().relativize(it.toPath()).toString().substringBefore(File.separatorChar) in setOf("receipts", "proforma_pdfs", "documents", "pdfs", "logos") }
            .filter { it.isFile && !FilesCompat.isSymlink(it) }
            .map { root.toPath().relativize(it.toPath()).toString().replace(File.separatorChar, '/') }
            .filter { path -> BackupArchive.allowed(path, logo) || listOf(".bak", ".new").any { path.endsWith(it) && BackupArchive.allowed(path.removeSuffix(it), logo) } }.toList()
    }
    private fun rollback(ctx: Context, transaction: File, journal: JSONObject) {
        val files = journal.getJSONArray("files")
        for (i in files.length() - 1 downTo 0) {
            val row = files.getJSONObject(i); val path = row.getString("path")
            check(transactionAllowed(path)) { "Kurtarma günlüğünde geçersiz yol." }
            val live = DataFiles.resolve(ctx, path); val old = File(transaction, "rollback/$path")
            if (old.exists()) {
                if (live.exists()) check(live.delete()) { "Yarım geri yükleme kaldırılamadı." }
                live.parentFile?.mkdirs(); check(old.renameTo(live)) { "Önceki dosya kurtarılamadı: $path" }
            } else if (!row.getBoolean("existed") && live.exists()) check(live.delete()) { "Yarım dosya kaldırılamadı." }
        }
        // Mark rollback completed before cleanup; recovery can repeat safely if the process stops here.
    }
    private fun preserveRollback(ctx: Context, transaction: File) {
        val rollback = File(transaction, "rollback")
        if (rollback.exists()) {
            val target = File(directory(ctx), "recovery_before_restore_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
            check(rollback.renameTo(target)) { "Geri yükleme öncesi ham dosyalar saklanamadı." }
            directory(ctx).listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("recovery_before_restore_") }
                .sortedByDescending { it.name }.drop(2).forEach { it.deleteRecursively() }
        }
    }
    private fun atomicJournal(file: File, value: JSONObject) {
        file.parentFile?.mkdirs(); val atomic = AtomicFile(file); val stream = atomic.startWrite()
        try { stream.write(value.toString().toByteArray()); stream.flush(); stream.fd.sync(); atomic.finishWrite(stream) }
        catch(e: Throwable) { atomic.failWrite(stream); throw e }
    }
    private object FilesCompat { fun isSymlink(file: File) = java.nio.file.Files.isSymbolicLink(file.toPath()) }
}

class BackupWorker(context: Context, params: WorkerParameters): CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            BackupManager.recoverInterruptedRestore(applicationContext)
            if (DataFiles.readText(applicationContext, "werkbon_data.json") == null) return@withContext Result.success()
            BackupManager.createBackup(applicationContext, isAuto = true)
            if (BackupManager.status(applicationContext).externalError.isNotBlank() && runAttemptCount < 3) Result.retry() else Result.success()
        } catch (_: Exception) { if (runAttemptCount < 3) Result.retry() else Result.failure() }
    }
}
