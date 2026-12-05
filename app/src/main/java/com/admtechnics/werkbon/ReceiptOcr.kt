package com.admtechnics.werkbon

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Bundled Latin recognition runs on the phone; receipt images are not uploaded. */
object ReceiptOcr {
    suspend fun read(context: Context, photo: File): ReceiptFields = withContext(Dispatchers.IO) {
        check(photo.isFile && photo.length() in 1..25L * 1024 * 1024) { "Fiş görseli bulunamadı veya çok büyük." }
        val image = InputImage.fromFilePath(context, Uri.fromFile(photo))
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val recognized = suspendCancellableCoroutine<Text> { continuation ->
                recognizer.process(image)
                    .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                    .addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
                    .addOnCanceledListener { continuation.cancel() }
            }
            ReceiptFieldsParser.parse(recognized.text)
        } finally { recognizer.close() }
    }
}

sealed interface ReceiptScanState {
    data object Idle : ReceiptScanState
    data object Reading : ReceiptScanState
    data class Ready(val fields: ReceiptFields) : ReceiptScanState
    data object Failed : ReceiptScanState
}
