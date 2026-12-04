package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** A generation record proves that a PDF was created, never that it was printed or delivered. */
enum class DocumentType { WERKBON, PROFORMA, WORK_STATEMENT }

data class GeneratedDocument(
    val id: String,
    val type: DocumentType,
    val projectCode: String,
    val projectLabel: String,
    val year: Int,
    val week: Int,
    val createdAt: String,
    val fileRelativePath: String,
    val recordId: String = "",
    val sha256: String = ""
)

/** Immutable PDF snapshots plus an append-only index, included in normal application backups. */
object DocumentStore {
    const val FILE_NAME = "werkbon_documents.json"
    const val DIRECTORY_NAME = "documents"

    fun load(ctx: Context): List<GeneratedDocument> = DataFiles.withLock {
        val raw = DataFiles.readText(ctx, FILE_NAME) ?: return@withLock emptyList()
        try {
            val root = JSONObject(raw)
            check(root.getInt("version") == 1) { "Desteklenmeyen belge geçmişi sürümü" }
            val array = root.getJSONArray("documents")
            val records = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                GeneratedDocument(
                    id = item.getString("id"),
                    type = DocumentType.valueOf(item.getString("type")),
                    projectCode = item.getString("projectCode"),
                    projectLabel = item.getString("projectLabel"),
                    year = item.getInt("year"), week = item.getInt("week"),
                    createdAt = item.getString("createdAt"),
                    fileRelativePath = item.getString("fileRelativePath"),
                    recordId = item.optString("recordId"), sha256 = item.optString("sha256")
                ).also { document ->
                    require(document.id.isNotBlank() && document.projectCode.isNotBlank()) { "Belge kimliği veya proje kodu eksik" }
                    require(document.year in 1900..9999 && document.week in 1..53) { "Belge dönemi geçersiz" }
                    require(document.fileRelativePath.startsWith("$DIRECTORY_NAME/")) { "Belge yolu geçersiz" }
                    DataFiles.resolve(ctx, document.fileRelativePath)
                    LocalDateTime.parse(document.createdAt, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    require(document.sha256.isBlank() || document.sha256.matches(Regex("[0-9a-f]{64}"))) { "Belge özeti geçersiz" }
                }
            }
            require(records.map { it.id }.distinct().size == records.size) { "Belge kimliği tekrarlanıyor" }
            records
        } catch (e: Exception) {
            throw IllegalStateException("Belge geçmişi okunamadı. Mevcut dosya korunuyor; yedekten kurtarma kullanılabilir.", e)
        }
    }

    /** Call only after a new PDF is successfully generated. Opening an old PDF is not generation. */
    fun record(
        ctx: Context,
        type: DocumentType,
        projectCode: String,
        projectLabel: String,
        year: Int,
        week: Int,
        source: File,
        recordId: String = ""
    ): GeneratedDocument = DataFiles.withLock {
        require(projectCode.isNotBlank() && projectLabel.isNotBlank()) { "Belge için proje bilgisi gerekli" }
        require(year in 1900..9999 && week in 1..53) { "Belge dönemi geçersiz" }
        require(source.isFile && source.length() > 5 && isPdf(source)) { "Oluşturulan PDF dosyası okunamıyor" }
        // Read first: an unreadable index must never be replaced with a new empty history.
        val existing = load(ctx)
        val contentHash = sha256(source)
        existing.lastOrNull {
            it.type == type && it.projectCode.equals(projectCode.trim(), true) && it.year == year && it.week == week &&
                it.recordId == recordId && it.sha256 == contentHash && file(ctx, it) != null
        }?.let { return@withLock it }
        val id = UUID.randomUUID().toString()
        val relativePath = "$DIRECTORY_NAME/$id.pdf"
        DataFiles.write(ctx, relativePath) { output -> source.inputStream().use { input -> input.copyTo(output) } }
        val snapshot = DataFiles.resolve(ctx, relativePath)
        check(sha256(snapshot) == contentHash) { "PDF kopyası doğrulanamadı" }
        val document = GeneratedDocument(
            id, type, projectCode.trim(), projectLabel.trim(), year, week,
            LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), relativePath, recordId, contentHash
        )
        val json = JSONArray()
        (existing + document).forEach { item ->
            json.put(JSONObject()
                .put("id", item.id).put("type", item.type.name)
                .put("projectCode", item.projectCode).put("projectLabel", item.projectLabel)
                .put("year", item.year).put("week", item.week).put("createdAt", item.createdAt)
                .put("fileRelativePath", item.fileRelativePath).put("recordId", item.recordId).put("sha256", item.sha256))
        }
        DataFiles.writeText(ctx, FILE_NAME, JSONObject().put("version", 1).put("documents", json).toString())
        document
    }

    /** Null means the original is missing, outside the document directory, or no longer intact. */
    fun file(ctx: Context, document: GeneratedDocument): File? = DataFiles.withLock {
        try {
            if (!document.fileRelativePath.startsWith("$DIRECTORY_NAME/")) return@withLock null
            val candidate = DataFiles.resolve(ctx, document.fileRelativePath)
            if (!candidate.isFile || !isPdf(candidate)) return@withLock null
            if (document.sha256.isNotBlank() && sha256(candidate) != document.sha256) return@withLock null
            candidate
        } catch (_: Exception) { null }
    }

    /** Also validates the legacy UUID cache against a known immutable original when available. */
    internal fun matchesOriginal(file: File, expectedHash: String): Boolean = try {
        file.isFile && file.length() > 5 && isPdf(file) && (expectedHash.isBlank() || sha256(file) == expectedHash)
    } catch (_: Exception) { false }

    private fun isPdf(file: File): Boolean = file.inputStream().use { input ->
        val header = ByteArray(5)
        input.read(header) == header.size && header.contentEquals("%PDF-".toByteArray(Charsets.US_ASCII))
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
