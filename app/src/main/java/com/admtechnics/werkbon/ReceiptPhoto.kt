package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.InputStream
import kotlin.math.min
import kotlin.math.sqrt

/** Prepare a readable, upright receipt without the former 1600 px / quality 80 loss. */
internal object ReceiptPhoto {
    const val MAX_INPUT_BYTES = 25L * 1024 * 1024
    private const val MAX_DECODE_PIXELS = 12_000_000L
    private const val MAX_DECODE_EDGE = 8192
    private const val MAX_OUTPUT_PIXELS = 8_000_000L
    private const val MAX_OUTPUT_EDGE = 4096
    private val importLock = Any()

    /** A recreated editor can resume the same import even after its temporary source was removed. */
    fun store(context: Context, name: String, pending: File, sourceUri: Uri?) = synchronized(importLock) {
        require(name.matches(Regex("r_[0-9a-fA-F-]+\\.jpg"))) { "Geçersiz fiş dosyası." }
        val saved = DataFiles.resolve(context, "receipts/$name")
        if (saved.isFile && saved.length() > 0) {
            pending.delete()
            return@synchronized
        }
        try {
            if (sourceUri != null) {
                val input = context.contentResolver.openInputStream(sourceUri) ?: error("Dosya okunamadı")
                input.use { copySource(it, pending) }
            }
            prepare(pending)
            DataFiles.write(context, "receipts/$name") { output -> pending.inputStream().use { it.copyTo(output) } }
        } finally {
            pending.delete()
        }
    }

    internal fun decodeSample(width: Int, height: Int): Int {
        require(width > 0 && height > 0) { "Lütfen bir fotoğraf veya görsel dosyası seçin." }
        var sample = 1
        while (true) {
            val w = (width.toLong() + sample - 1) / sample
            val h = (height.toLong() + sample - 1) / sample
            if (w * h <= MAX_DECODE_PIXELS && maxOf(w, h) <= MAX_DECODE_EDGE) return sample
            sample *= 2
        }
    }

    internal fun outputSize(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = min(1.0, min(MAX_OUTPUT_EDGE.toDouble() / maxOf(width, height),
            sqrt(MAX_OUTPUT_PIXELS.toDouble() / (width.toLong() * height))))
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }

    fun copySource(input: InputStream, target: File) {
        target.outputStream().use { output ->
            val buffer = ByteArray(16 * 1024)
            var count = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                count += read
                require(count <= MAX_INPUT_BYTES) { "Fotoğraf en fazla 25 MB olabilir." }
                output.write(buffer, 0, read)
            }
        }
    }

    /** Bounded upright decode shared by photo storage and OCR; caller owns bitmap. */
    internal fun decodeUpright(file: File): Bitmap {
        require(file.isFile && file.length() in 1..MAX_INPUT_BYTES) { "Fotoğraf boş veya 25 MB sınırından büyük." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val sample = decodeSample(bounds.outWidth, bounds.outHeight)
        val orientation = runCatching { ExifInterface(file.path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        var bitmap = BitmapFactory.decodeFile(file.path, options) ?: error("Fotoğraf açılamadı.")
        try {
            val (width, height) = outputSize(bitmap.width, bitmap.height)
            if (width != bitmap.width || height != bitmap.height) {
                val resized = Bitmap.createScaledBitmap(bitmap, width, height, true)
                if (resized !== bitmap) { bitmap.recycle(); bitmap = resized }
            }
            val matrix = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
                }
            }
            if (!matrix.isIdentity) {
                val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (upright !== bitmap) { bitmap.recycle(); bitmap = upright }
            }
            return bitmap
        } catch (failure: Throwable) {
            bitmap.recycle()
            throw failure
        }
    }

    fun prepare(file: File) {
        val bitmap=decodeUpright(file)
        try {
            // Keep the source intact if encoding fails or is interrupted.
            val atomic = AtomicFile(file)
            val output = atomic.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)) { "Fotoğraf hazırlanamadı." }
                output.flush()
                output.fd.sync()
                atomic.finishWrite(output)
            } catch (failure: Throwable) {
                atomic.failWrite(output)
                throw failure
            }
        } finally {
            bitmap.recycle()
        }
    }
}
