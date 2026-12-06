package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DocumentStoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun pdf(revision: String): File {
        val file = File(context.cacheDir, "document-source.pdf")
        PDDocument().use { document ->
            document.documentInformation.title = revision
            document.addPage(PDPage(PDRectangle.A4))
            document.save(file)
        }
        return file
    }
    private fun record(source: File, type: DocumentType = DocumentType.WERKBON, recordId: String = "") =
        DocumentStore.record(context, type, "E260315", "E260315 - Groningen", 2026, 48, source, recordId)

    @Test fun generatedOriginalRemainsIntactWhenSourceIsRegenerated() {
        val source = pdf("first revision")
        val firstBytes = source.readBytes()
        val first = record(source)
        val same = record(source)
        assertEquals(first, same)
        assertEquals(1, DocumentStore.load(context).size)
        val second = record(pdf("corrected revision"))
        assertNotEquals(first.id, second.id)
        assertArrayEquals(firstBytes, DocumentStore.file(context, first)!!.readBytes())
        assertEquals(2, DocumentStore.load(context).size)
        assertEquals(DocumentType.WERKBON, first.type)
        assertEquals("E260315", first.projectCode)
        assertEquals("", first.recordId)
    }

    @Test fun optedOutCustomerStatementPreservesItsDocumentTypeAndOriginalLink() {
        val document = record(pdf("work statement"), DocumentType.WORK_STATEMENT, "record-1")
        val stored = DocumentStore.load(context).single()
        assertEquals(document, stored)
        assertEquals("Çalışma dökümü", documentTypeLabel(stored.type))
        val proforma = Proforma("record-1", stored.projectLabel, "04/12/2026", emptyList(), year = 2026, week = 48)
        assertEquals(DocumentStore.file(context, stored), originalProformaPdf(context, proforma))
    }

    @Test fun missingOriginalDoesNotBecomeARecreatedOrDeliveredDocument() {
        val document = record(pdf("missing file"))
        DocumentStore.file(context, document)!!.delete()
        assertNull(DocumentStore.file(context, document))
        assertEquals(listOf(document), DocumentStore.load(context))
        assertNull(originalProformaPdf(context, Proforma("old-record", document.projectLabel, "01/11/2026", emptyList())))
    }

    @Test fun aCorruptIndexIsNotOverwrittenByANewGeneration() {
        val index = File(context.filesDir, DocumentStore.FILE_NAME)
        index.writeText("{broken-index")
        assertThrows(IllegalStateException::class.java) { record(pdf("new revision")) }
        assertEquals("{broken-index", index.readText())
    }

    @Test fun documentPathsCannotEscapeThePrivateDocumentDirectory() {
        val document = record(pdf("path guard"))
        assertNull(DocumentStore.file(context, document.copy(fileRelativePath = "../werkbon_data.json")))
        assertNull(DocumentStore.file(context, document.copy(fileRelativePath = "werkbon_data.json")))
        val snapshot = DocumentStore.file(context, document)!!
        snapshot.appendText("changed after generation")
        assertNull(DocumentStore.file(context, document))
    }
    @Test fun werkbonWithSameRecordIdNeverImpersonatesTheProformaOriginal() {
        val work = record(pdf("unrelated work report"), DocumentType.WERKBON, "shared-id")
        val proforma = Proforma("shared-id", work.projectLabel, "04/12/2026", emptyList())
        assertNull(originalProformaPdf(context, proforma))
        val correct = record(pdf("correct original"), DocumentType.PROFORMA, "shared-id")
        assertEquals(DocumentStore.file(context, correct), originalProformaPdf(context, proforma))
        record(pdf("another genuine proforma"), DocumentType.PROFORMA, "shared-id")
        assertNull(originalProformaPdf(context, proforma))
    }

    @Test fun originalLookupPrefersVerifiedSnapshotAndChecksLegacyFallbackBytes() {
        val source = pdf("original")
        val bytes = source.readBytes()
        val generated = record(source, DocumentType.PROFORMA, "linked-record")
        val proforma = Proforma("linked-record", generated.projectLabel, "04/12/2026", emptyList())
        val cached = File(context.filesDir, "proforma_pdfs/Proforma_linked-record.pdf")
        cached.parentFile?.mkdirs()
        cached.writeBytes(bytes + "damaged cache body".toByteArray())
        assertEquals(DocumentStore.file(context, generated), originalProformaPdf(context, proforma))
        DocumentStore.file(context, generated)!!.delete()
        assertNull(originalProformaPdf(context, proforma))
        cached.writeBytes(bytes)
        assertEquals(cached.canonicalFile, originalProformaPdf(context, proforma)?.canonicalFile)
    }

}
