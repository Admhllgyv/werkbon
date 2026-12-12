package com.admtechnics.werkbon

import android.content.Context
import androidx.core.content.FileProvider
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Export labels are derived from PDF history. The immutable snapshot's path stays unchanged. */
internal fun pdfExportFilename(kind: String, projectCode: String, projectName: String, week: Int): String {
    fun clean(value: String, maxBytes: Int): String {
        val safe = value.replace(Regex("""[\p{Cc}\p{Cf}<>:"/\\|?*#]"""), " ")
            .replace(Regex("""\s+"""), " ").trim(' ', '.')
        val result = StringBuilder()
        var bytes = 0
        for (codePoint in safe.codePoints().toArray()) {
            val text = String(Character.toChars(codePoint))
            val size = text.toByteArray(Charsets.UTF_8).size
            if (bytes + size > maxBytes) break
            result.append(text)
            bytes += size
        }
        return result.toString().trimEnd(' ', '.')
    }
    val code = clean(projectCode, 64).ifBlank { "Proje" }
    val name = clean(projectName, 140).ifBlank { code }
    return "$kind $code $name W$week.pdf"
}

internal fun pdfExportName(ctx: Context, file: File, preferredName: String? = null): String {
    preferredName?.let { return it }
    val parent = file.canonicalFile.parentFile
    if (parent == File(ctx.filesDir, DocumentStore.DIRECTORY_NAME).canonicalFile) {
        val record = DocumentStore.load(ctx).singleOrNull {
            it.fileRelativePath == DocumentStore.DIRECTORY_NAME + "/" + file.name
        } ?: return file.name
        val kind = when (record.type) {
            DocumentType.WERKBON -> "Werkbon"
            DocumentType.PROFORMA -> "Proforma"
            DocumentType.WORK_STATEMENT -> "Werkstaat"
        }
        val prefix = record.projectCode + " - "
        val name = if (record.projectLabel.startsWith(prefix, ignoreCase = true))
            record.projectLabel.drop(prefix.length) else record.projectLabel
        return pdfExportFilename(kind, record.projectCode, name, record.week)
    }
    if (parent == File(ctx.filesDir, "proforma_pdfs").canonicalFile &&
        file.name.startsWith("Proforma_") && file.extension == "pdf") {
        val id = file.nameWithoutExtension.removePrefix("Proforma_")
        val state = Store.load(ctx)
        val record = state.proformas.singleOrNull { it.id == id } ?: return file.name
        if (record.week !in 1..53) return file.name
        val label = record.projectName
        val code = label.substringBefore(" - ", "").ifBlank { resolveProject(state, label)?.code.orEmpty() }
        if (code.isBlank()) return file.name
        val name = label.substringAfter(" - ", resolveProject(state, label)?.name ?: label)
        return pdfExportFilename("Proforma", code, name, record.week)
    }
    return file.name
}

class PdfShareProvider : FileProvider()

internal fun createNamedPdfShareCopy(ctx: Context, original: File, displayName: String): File {
    val root = File(ctx.cacheDir, "pdf-sharing")
    check(root.isDirectory || root.mkdirs() || root.isDirectory)
    val expiresBefore = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
    root.listFiles().orEmpty().filter { it.lastModified() < expiresBefore }.forEach { it.deleteRecursively() }
    // A receiving app can read either the display name or the URI's file path.
    // Separate directories keep identical document names from replacing other versions in flight.
    val directory = Files.createTempDirectory(root.toPath(), "export-").toFile()
    return try {
        original.copyTo(File(directory, displayName))
    } catch (e: Exception) {
        directory.deleteRecursively()
        throw e
    }
}
