package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Bundled Latin recognition plus bounded local image variants; no receipt is uploaded. */
object ReceiptOcr {
    suspend fun read(context: Context, photo: File, thorough:Boolean=false): ReceiptFields = withContext(Dispatchers.IO) {
        check(photo.isFile && photo.length() in 1..ReceiptPhoto.MAX_INPUT_BYTES) { "Fiş görseli bulunamadı veya çok büyük." }
        val original=ReceiptPhoto.decodeUpright(photo)
        val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val texts=mutableListOf<String>()
        try {
            suspend fun pass(bitmap:Bitmap){
                currentCoroutineContext().ensureActive()
                try{
                    val recognized=recognize(recognizer,bitmap)
                    currentCoroutineContext().ensureActive()
                    if(recognized.text.isNotBlank())texts.add(recognized.text)
                    val lines=recognized.textBlocks.flatMap{it.lines}
                    val positioned=lines.mapNotNull{line->line.boundingBox?.let{r->
                        ReceiptOcrEvidence.Line(line.text,r.left,r.top,r.right,r.bottom)
                    }}
                    if(positioned.size==lines.size){
                        val ordered=ReceiptOcrEvidence.spatialText(positioned)
                        if(ordered.isNotBlank()&&ordered!=recognized.text)texts.add(ordered)
                    }
                }catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){/* A failed pass does not erase the other evidence. */}
            }
            suspend fun variant(sharpen:Boolean){
                currentCoroutineContext().ensureActive()
                val bitmap=ReceiptImagePasses.enhanced(original,sharpen)
                try{pass(bitmap)}finally{bitmap.recycle()}
            }
            pass(original)
            var result=ReceiptOcrEvidence.resolve(texts)
            if(thorough||result.bankTransaction||ReceiptOcrEvidence.needsMore(result)){
                variant(false)
                result=ReceiptOcrEvidence.resolve(texts)
            }
            if(thorough||ReceiptOcrEvidence.needsMore(result)){
                variant(true)
                result=ReceiptOcrEvidence.resolve(texts)
            }
            check(texts.isNotEmpty()){"Fiş otomatik okunamadı."}
            result
        }finally{
            recognizer.close()
            original.recycle()
        }
    }

    // Wait for ML Kit to release the input before recycling a temporary bitmap,
    // even if the editor was closed in the meantime.
    private suspend fun recognize(recognizer:TextRecognizer,bitmap:Bitmap):Text = suspendCoroutine{continuation->
        recognizer.process(InputImage.fromBitmap(bitmap,0))
            .addOnSuccessListener{continuation.resume(it)}
            .addOnFailureListener{continuation.resumeWithException(it)}
            .addOnCanceledListener{continuation.resumeWithException(CancellationException("Fiş okuma iptal edildi."))}
    }
}

sealed interface ReceiptScanState {
    data object Idle : ReceiptScanState
    data object Reading : ReceiptScanState
    data class Ready(val fields: ReceiptFields) : ReceiptScanState
    data object Failed : ReceiptScanState
}
