package com.admtechnics.werkbon

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.OutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One process-wide lock for persisted records, snapshots and restore transactions. */
object DataFiles {
    private val lock = ReentrantLock(true)

    fun <T> withLock(block: () -> T): T = lock.withLock(block)

    fun resolve(ctx: Context, relativeName: String): File {
        require(relativeName.isNotBlank() && !relativeName.startsWith('/') && !relativeName.contains('\\')) { "Geçersiz dosya yolu" }
        require(relativeName.split('/').none { it.isBlank() || it == "." || it == ".." }) { "Geçersiz dosya yolu" }
        val root = ctx.filesDir.canonicalFile
        val file = File(root, relativeName).canonicalFile
        require(file.toPath().startsWith(root.toPath()) && file != root) { "Dosya uygulama klasörünün dışında" }
        return file
    }

    /** Missing and unreadable are deliberately different: callers must not reset corrupt records. */
    fun readText(ctx: Context, relativeName: String): String? = withLock {
        val file = resolve(ctx, relativeName)
        if (!file.exists() && !File(file.path + ".bak").exists()) return@withLock null
        try {
            AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            throw IllegalStateException("$relativeName okunamadı. Mevcut dosya korunuyor; yedekten kurtarma kullanılabilir.", e)
        }
    }

    fun writeText(ctx: Context, relativeName: String, text: String) = write(ctx, relativeName) { it.write(text.toByteArray(Charsets.UTF_8)) }

    /** Writer must leave the supplied stream open; AtomicFile owns finish/fail and fsync. */
    fun write(ctx: Context, relativeName: String, writer: (OutputStream) -> Unit) {
        withLock {
            val file = resolve(ctx, relativeName)
            check(file.parentFile?.mkdirs() == true || file.parentFile?.isDirectory == true) { "Kayıt klasörü oluşturulamadı" }
            val atomic = AtomicFile(file)
            val stream = atomic.startWrite()
            try {
                writer(stream)
                stream.flush()
                stream.fd.sync()
                atomic.finishWrite(stream)
            } catch (e: Throwable) {
                atomic.failWrite(stream)
                throw e
            }
            BackupManager.dataChanged(ctx)
        }
    }
}
