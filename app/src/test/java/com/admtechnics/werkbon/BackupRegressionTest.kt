package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val receipts = byteArrayOf(1, 25, 30, 80, 120)
    private val logo = byteArrayOf(4, 8, 15, 16, 23, 42)
    private val pdf = "%PDF-1.4\nOriginal immutable fixture\n%%EOF".toByteArray()

    @Before fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.cacheDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.getSharedPreferences("werkbon_backup_status_v1", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(TeamRestoreGate.PREFS,Context.MODE_PRIVATE).edit().clear().commit()
    }
    private fun fixture(): AppState {
        val state = Store.defaults().copy(compName = "Restore fixture", compLogoPath = File(context.filesDir, "logos/logo.img").path,
            customers = listOf(Customer("GOZEN", btw = "BE123", proformaRequired = false,
                agreements = listOf(CustomerAgreement(2026,32.0,"Test agreement"),CustomerAgreement(2027,34.5)))),
            projects = listOf(Project("E260001", "Work", "GOZEN", "Hasselt")))
        Store.save(context, state)
        DataFiles.write(context, "logos/logo.img") { it.write(logo) }
        WeekStore.save(context, mapOf("2026-W48" to listOf(WorkEntry(0,"E260001 - Work","Adem",420,45,945))))
        ExpenseStore.save(context, mapOf("2026-W48" to listOf(Expense("receipt",0,"E260001 - Work","Parking",12.34,"receipt.jpg"))))
        DataFiles.write(context,"receipts/receipt.jpg") { it.write(receipts) }
        DataFiles.write(context,"week48.pdf") { it.write(pdf) }
        DataFiles.write(context,"proforma_pdfs/Proforma_original.pdf") { it.write(pdf) }
        DocumentStore.record(context,DocumentType.WERKBON,"E260001","E260001 - Work",2026,48,File(context.filesDir,"week48.pdf"))
        return state
    }
    private fun readZip(file: File): LinkedHashMap<String,ByteArray> = ZipFile(file).use { zip ->
        linkedMapOf<String,ByteArray>().also { entries -> zip.entries().asSequence().forEach { e -> entries[e.name] = zip.getInputStream(e).use { it.readBytes() } } }
    }
    private fun mutate(source: File, edit: (LinkedHashMap<String,ByteArray>,JSONObject) -> Unit): File {
        val entries = readZip(source)
        val manifest = JSONObject(entries.getValue("manifest.json").toString(Charsets.UTF_8))
        edit(entries, manifest)
        entries["manifest.json"] = manifest.toString().toByteArray()
        return File(context.cacheDir,"mutated-${System.nanoTime()}.zip").also { result ->
            ZipOutputStream(result.outputStream()).use { zip -> entries.forEach { (name,bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
        }
    }
    private fun hash(bytes:ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun unchangedAfterRejected(file:File) {
        val before = File(context.filesDir,"werkbon_data.json").readBytes()
        assertThrows(Exception::class.java) { BackupManager.restoreData(context,file) }
        assertArrayEquals(before, File(context.filesDir,"werkbon_data.json").readBytes())
        assertArrayEquals(receipts, File(context.filesDir,"receipts/receipt.jpg").readBytes())
    }

    @Test fun restoringOldBackupPausesAutomaticPublicationAndTransferUntilExplicitReview(){
        val old=fixture()
        val archive=BackupManager.createBackup(context)
        Store.save(context,old.copy(compName="Newer fixture"))
        assertFalse(TeamRestoreGate.paused(context))
        assertTrue(TeamRestoreGate.tryBeginPublication(context))
        try{
            assertThrows(IllegalStateException::class.java){BackupManager.restoreData(context,archive)}
            assertEquals("Newer fixture",Store.load(context).compName)
        }finally{TeamRestoreGate.endPublication()}
        BackupManager.restoreData(context,archive)
        assertEquals(old.compName,Store.load(context).compName)
        assertTrue(TeamRestoreGate.paused(context))
        assertFalse(TeamRestoreGate.tryBeginPublication(context))
        assertFalse(TeamCorrectionSync.tryBeginTransfer(context))
        assertTrue(TeamRestoreGate.tryBeginPublication(context,allowPaused=true))
        TeamRestoreGate.endPublication()
        assertTrue("An unsuccessful review or management-only publication must not clear the barrier",TeamRestoreGate.paused(context))
        assertTrue(TeamRestoreGate.tryBeginPublication(context,allowPaused=true))
        try{TeamRestoreGate.finishReviewedPublication(context)}finally{TeamRestoreGate.endPublication()}
        assertFalse(TeamRestoreGate.paused(context))
        assertTrue(TeamRestoreGate.tryBeginPublication(context))
        TeamRestoreGate.endPublication()
    }
    @Test fun clearedTeamHistorySurvivesBackupWithoutChangingHoursOrSourceDecisions(){
        fixture()
        val url="https://portal.example.test"
        val row=JSONObject().put("id","synthetic-cancelled").put("status","cancelled").put("revision",2)
        val original=WeekStore.load(context)
        TeamHistoryDismissals.dismiss(context,url,listOf("work" to row))
        assertTrue(TeamHistoryDismissals.visible(context,url,"work",listOf(row)).isEmpty())
        val archive=BackupManager.createBackup(context)
        assertTrue(readZip(archive).keys.any{it.endsWith(TeamHistoryDismissals.FILE)})
        DataFiles.writeText(context,TeamHistoryDismissals.FILE,"{}")
        BackupManager.restoreData(context,archive)
        assertTrue(TeamHistoryDismissals.visible(context,url,"work",listOf(row)).isEmpty())
        assertEquals(original,WeekStore.load(context))
    }

    @Test fun downloadedWorkInboxIsIncludedInVerifiedBackup(){
        fixture()
        val url="https://portal.example.test"
        val raw=JSONObject().put("id","synthetic-inbox").put("workerId","synthetic-worker").put("projectId","synthetic-project")
            .put("status","submitted").put("revision",1).put("workDate","2026-12-04")
            .put("start","07:00").put("end","15:45").put("breakMinutes",45)
        TeamWorkInbox.receive(context,url,JSONObject().put("entries",JSONArray(listOf(raw))))
        val archive=BackupManager.createBackup(context)
        assertTrue(readZip(archive).keys.any{it.endsWith(TeamWorkInbox.FILE)})
        DataFiles.writeText(context,TeamWorkInbox.FILE,"{}")
        assertTrue(TeamWorkInbox.pending(context,url).isEmpty())
        BackupManager.restoreData(context,archive)
        assertEquals("synthetic-inbox",TeamWorkInbox.pending(context,url).single().getString("id"))
        assertTrue(TeamRestoreGate.paused(context))
    }

    @Test fun emptyOptionalActivityMetadataSupportsBackupAndRestore(){
        Store.save(context,Store.defaults())
        DataFiles.writeText(context,ProjectActivity.FILE,"{}")
        assertTrue(ProjectActivity.load(context).isEmpty())
        val backup=BackupManager.createBackup(context)
        BackupManager.restoreData(context,backup)
        assertTrue(ProjectActivity.load(context).isEmpty())
        DataFiles.writeText(context,ProjectActivity.FILE,"{\"version\":99}")
        assertThrows(IllegalArgumentException::class.java){ProjectActivity.load(context)}
    }

    @Test fun fullArchiveRestoresRecordsReceiptsLogoPdfAndHistoryAfterLoss() {
        val expected = fixture()
        val expectedWork = WeekStore.load(context)
        val expectedExpenses = ExpenseStore.load(context)
        val expectedDocuments = DocumentStore.load(context)
        val expectedActivity=ProjectActivity.load(context)
        assertTrue(expectedActivity.isNotEmpty())
        val backup = BackupManager.createBackup(context)
        val preview = BackupManager.inspectBackup(context, backup)
        assertFalse(preview.legacy)
        assertTrue(preview.fileCount >= 9)
        val names = readZip(backup).keys
        assertFalse(names.any { it.contains("backups/") || it.contains("backup_work/") })
        File(context.filesDir,"werkbon_data.json").writeText("{corrupt current state")
        File(context.filesDir,"receipts").deleteRecursively()
        File(context.filesDir,"logos").deleteRecursively()
        File(context.filesDir,"documents").deleteRecursively()
        File(context.filesDir,"proforma_pdfs").deleteRecursively()
        File(context.filesDir,"week48.pdf").delete()
        DataFiles.write(context,"documents/unrelated-new.pdf") { it.write("later file".toByteArray()) }
        BackupManager.restoreData(context, backup)
        assertEquals(expected,Store.load(context))
        assertEquals(expectedWork,WeekStore.load(context))
        assertEquals(expectedExpenses,ExpenseStore.load(context))
        assertEquals(expectedDocuments,DocumentStore.load(context))
        assertEquals(expectedActivity,ProjectActivity.load(context))
        assertArrayEquals(receipts,File(context.filesDir,"receipts/receipt.jpg").readBytes())
        assertArrayEquals(logo,File(Store.load(context).compLogoPath).readBytes())
        assertArrayEquals(pdf,File(context.filesDir,"week48.pdf").readBytes())
        assertArrayEquals(pdf,File(context.filesDir,"proforma_pdfs/Proforma_original.pdf").readBytes())
        assertArrayEquals(pdf,DocumentStore.file(context,expectedDocuments.single())!!.readBytes())
        assertFalse(File(context.filesDir,"documents/unrelated-new.pdf").exists())
        assertTrue(BackupManager.directory(context).listFiles().orEmpty().any { it.name.startsWith("recovery_before_restore_") })
    }

    @Test fun changedPayloadChecksumIsRejectedBeforeTouchingLiveData() {
        fixture(); val backup=BackupManager.createBackup(context)
        val changed=mutate(backup) { entries,_ -> entries["payload/receipts/receipt.jpg"]=byteArrayOf(9,9,9,9,9) }
        unchangedAfterRejected(changed)
    }
    @Test fun pathTraversalIsRejectedBeforeAnyFileEscapesStaging() {
        fixture(); val backup=BackupManager.createBackup(context)
        val bad=mutate(backup) { entries,manifest ->
            val bytes="must not escape".toByteArray()
            entries["payload/../outside.txt"]=bytes
            manifest.getJSONArray("files").put(JSONObject().put("path","../outside.txt").put("size",bytes.size).put("sha256",hash(bytes)))
        }
        unchangedAfterRejected(bad)
        assertFalse(File(context.filesDir,"outside.txt").exists())
        assertFalse(File(context.filesDir,"restore_transaction/outside.txt").exists())
    }
    @Test fun OversizedEntryIsRejectedWithoutAllocatingItsDeclaredSize() {
        fixture(); val backup=BackupManager.createBackup(context)
        val bad=mutate(backup) { _,manifest -> manifest.getJSONArray("files").getJSONObject(0).put("size",BackupArchive.MAX_ARCHIVE_BYTES+1) }
        unchangedAfterRejected(bad)
    }
    @Test fun missingDatasetAndSyntacticallyValidButInvalidRecordsCannotResetTheApp() {
        fixture(); val backup=BackupManager.createBackup(context)
        val missing=mutate(backup) { entries,manifest ->
            entries.remove("payload/werkbon_weeks.json")
            val all=manifest.getJSONArray("files")
            manifest.put("files",JSONArray().also { a -> for(i in 0 until all.length()) if(all.getJSONObject(i).getString("path")!="werkbon_weeks.json") a.put(all.getJSONObject(i)) })
        }
        unchangedAfterRejected(missing)
        val invalid=mutate(backup) { entries,manifest ->
            val bytes="{\"workers\":\"not an array\"}".toByteArray(); entries["payload/werkbon_data.json"]=bytes
            val all=manifest.getJSONArray("files")
            for(i in 0 until all.length()) all.getJSONObject(i).let { if(it.getString("path")=="werkbon_data.json") it.put("size",bytes.size).put("sha256",hash(bytes)) }
        }
        unchangedAfterRejected(invalid)
    }
    @Test fun legacyJsonRestoresItsRecordsAndPreservesCurrentFiles() {
        val original=fixture()
        val legacy=File(context.cacheDir,"legacy.json").also { it.writeText(JSONObject().put("werkbon_data",JSONObject(File(context.filesDir,"werkbon_data.json").readText())).toString()) }
        Store.save(context,original.copy(compName="Changed later"))
        val preview=BackupManager.inspectBackup(context,legacy)
        assertTrue(preview.legacy)
        BackupManager.restoreData(context,legacy)
        assertEquals(original.compName,Store.load(context).compName)
        assertArrayEquals(receipts,File(context.filesDir,"receipts/receipt.jpg").readBytes())
        assertArrayEquals(pdf,File(context.filesDir,"week48.pdf").readBytes())
        assertEquals(1,DocumentStore.load(context).size)
    }
    @Test fun interruptedRestoreJournalRollsBackBeforeDataIsReadAndIsRepeatable() {
        val original=fixture()
        val transaction=File(context.filesDir,"restore_transaction").apply { mkdirs() }
        val live=File(context.filesDir,"werkbon_data.json")
        val rollback=File(transaction,"rollback/werkbon_data.json").apply { parentFile!!.mkdirs() }
        assertTrue(live.renameTo(rollback))
        live.writeText("{invalid halfway-installed data")
        File(context.filesDir,"documents/new.pdf").writeBytes(pdf)
        val rows=JSONArray().put(JSONObject().put("path","werkbon_data.json").put("existed",true))
            .put(JSONObject().put("path","documents/new.pdf").put("existed",false))
        File(transaction,"journal.json").writeText(JSONObject().put("version",1).put("phase","applying").put("files",rows).toString())
        BackupManager.recoverInterruptedRestore(context)
        assertEquals(original,Store.load(context))
        assertFalse(File(context.filesDir,"documents/new.pdf").exists())
        BackupManager.recoverInterruptedRestore(context)
        assertEquals(original,Store.load(context))
    }
    @Test fun committedRestoreJournalKeepsNewDataAndPreservesOldBytesForRecovery() {
        val original=fixture()
        val originalBytes=File(context.filesDir,"werkbon_data.json").readBytes()
        Store.save(context,original.copy(compName="Committed new state"))
        val transaction=File(context.filesDir,"restore_transaction").apply { mkdirs() }
        File(transaction,"rollback/werkbon_data.json").apply { parentFile!!.mkdirs(); writeBytes(originalBytes) }
        File(transaction,"journal.json").writeText(JSONObject().put("version",1).put("phase","committed").put("files",JSONArray()).toString())
        BackupManager.recoverInterruptedRestore(context)
        assertEquals("Committed new state",Store.load(context).compName)
        val recovery=BackupManager.directory(context).listFiles()!!.single { it.isDirectory }
        assertArrayEquals(originalBytes,File(recovery,"werkbon_data.json").readBytes())
    }
    @Test fun failedAtomicWritePreservesOldRecordAndInterruptedReadRecoversBackup() {
        val original=fixture()
        assertThrows(IOException::class.java) { DataFiles.write(context,"werkbon_data.json") { it.write("broken".toByteArray()); throw IOException("Simulated interrupted write") } }
        assertEquals(original,Store.load(context))
        val live=File(context.filesDir,"werkbon_data.json")
        assertTrue(live.renameTo(File(live.path+".bak")))
        BackupManager.validateCurrentData(context)
        assertEquals(original,Store.load(context))
    }
    @Test fun unchangedAutomaticBackupReusesVerifiedArchiveButNewDataCreatesAnother() {
        fixture()
        val first=BackupManager.createBackup(context,isAuto=true)
        assertEquals(first,BackupManager.createBackup(context,isAuto=true))
        assertEquals(1,BackupManager.localBackups(context).size)
        Store.save(context,Store.load(context).copy(compName="Saved change"))
        assertTrue(BackupManager.status(context).pendingChanges)
        val next=BackupManager.createBackup(context,isAuto=true)
        assertNotEquals(first,next)
        assertEquals(2,BackupManager.localBackups(context).size)
        assertFalse(BackupManager.status(context).pendingChanges)
    }
    @Test fun commitBeforeRevisionMarkerIsStillDetectedOnNextAutomaticBackup() {
        fixture()
        val first=BackupManager.createBackup(context,isAuto=true)
        // Simulates termination exactly after AtomicFile commit and before the revision update.
        val live=File(context.filesDir,"werkbon_data.json")
        live.writeText(JSONObject(live.readText()).put("compName","Written just before process termination").toString())
        val next=BackupManager.createBackup(context,isAuto=true)
        assertNotEquals(first,next)
        assertEquals(2,BackupManager.localBackups(context).size)
    }
    @Test fun missingOldAssetIsVisibleAsAWarningAndDoesNotInventAReplacement() {
        fixture()
        File(context.filesDir,"receipts/receipt.jpg").delete()
        val backup=BackupManager.createBackup(context)
        assertTrue(BackupManager.status(context).warning.contains("görselleri"))
        assertFalse(readZip(backup).containsKey("payload/receipts/receipt.jpg"))
    }
    @Test fun unavailableExternalProviderKeepsLocalBackupAndReportsNoExternalSuccess() {
        fixture()
        val original=BackupManager.createBackup(context)
        context.getSharedPreferences("werkbon_backup_status_v1",Context.MODE_PRIVATE).edit()
            .putString("external_uri","content://missing.provider/tree/no-access").putString("external_name","Unavailable test folder")
            .putString("external_hash",BackupArchive.sha256(original)).putString("external_file_uri","content://missing.provider/document/old-copy").commit()
        val file=BackupManager.createBackup(context,isAuto=true)
        val status=BackupManager.status(context)
        assertTrue(file.isFile)
        assertTrue(status.lastLocalAt>0)
        assertEquals(0,status.lastExternalAt)
        assertTrue(status.externalError.isNotBlank())
        assertEquals("",status.localError)
    }
    @Test fun exportedArchiveIsReadBackAndVerifiedThroughContentResolver() {
        fixture()
        val backup=BackupManager.createBackup(context)
        val destination=File(context.filesDir,"export_fixture.zip").apply { createNewFile() }
        val uri=androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".fileprovider",destination)
        BackupManager.writeAndVerify(context,backup,uri)
        assertArrayEquals(backup.readBytes(),destination.readBytes())
        assertFalse(BackupManager.inspectBackup(context,destination).legacy)
    }

    @Test fun explicitGoodBackupCanRecoverFromCorruptOldJournalWithoutDeletingItsEvidence() {
        val original=fixture()
        val archive=BackupManager.createBackup(context)
        val old=File(context.filesDir,"restore_transaction").apply { mkdirs() }
        File(old,"journal.json").writeText("{unreadable journal")
        File(old,"rollback/evidence.txt").apply { parentFile!!.mkdirs(); writeText("Preserve me") }
        assertThrows(Exception::class.java) { BackupManager.recoverInterruptedRestore(context) }
        BackupManager.restoreData(context,archive)
        assertEquals(original,Store.load(context))
        val quarantined=BackupManager.directory(context).listFiles()!!.single { it.name.startsWith("recovery_incomplete_") }
        assertEquals("Preserve me",File(quarantined,"rollback/evidence.txt").readText())
    }
    @Test fun backgroundPeriodicAndChangeJobsArePersistedWithUniqueWorkNames() {
        fixture()
        // Android Startup normally runs the manifest provider; a plain Robolectric Application
        // does not launch that provider automatically.
        androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().build())
        BackupManager.initialize(context)
        val manager=androidx.work.WorkManager.getInstance(context)
        try {
            val periodic=manager.getWorkInfosForUniqueWork("werkbon-full-backup-periodic-v1").get(10,java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(1,periodic.size)
            Store.save(context,Store.load(context).copy(compName="Background change"))
            val changed=manager.getWorkInfosForUniqueWork("werkbon-full-backup-change-v1").get(10,java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(1,changed.count { !it.state.isFinished })
            BackupManager.onAppBackgrounded(context)
            assertTrue(manager.getWorkInfosForUniqueWork("werkbon-full-backup-urgent-v1").get(10,java.util.concurrent.TimeUnit.SECONDS).isNotEmpty())
        } finally { manager.cancelAllWork().result.get(10,java.util.concurrent.TimeUnit.SECONDS) }
    }

    @Test fun version25UpgradeMakesFreshVerifiedSnapshotOfLegacyBytesBeforeSaving() {
        fixture()
        val dataFile = File(context.filesDir, "werkbon_data.json")
        val legacy = JSONObject(dataFile.readText())
        val customer = legacy.getJSONArray("customers").getJSONObject(0)
        customer.remove("agreements")
        DataFiles.writeText(context, "werkbon_data.json", legacy.toString())
        val originalBytes = dataFile.readBytes()
        val prefs = context.getSharedPreferences("werkbon_backup_status_v1", Context.MODE_PRIVATE)
        prefs.edit().putInt("initialized_version", 21).commit()
        BackupManager.initialize(context)
        val snapshot = BackupManager.localBackups(context).single()
        assertArrayEquals(originalBytes, readZip(snapshot).getValue("payload/werkbon_data.json"))
        assertArrayEquals(originalBytes, dataFile.readBytes())
        assertEquals(25, prefs.getInt("initialized_version", 0))
        assertFalse(BackupManager.inspectBackup(context, snapshot).legacy)
        BackupManager.initialize(context)
        assertEquals(listOf(snapshot), BackupManager.localBackups(context))
    }

    @Test fun invalidInputAndPartialLegacyCannotDiscardAnUnreadableExistingJournal() {
        fixture()
        val pending=File(context.filesDir,"restore_transaction").apply { mkdirs() }
        val journal=File(pending,"journal.json").apply { writeText("{broken journal") }
        File(pending,"rollback/evidence.txt").apply { parentFile!!.mkdirs(); writeText("Keep old bytes") }
        val invalid=File(context.cacheDir,"invalid.bin").apply { writeText("not a backup") }
        assertThrows(Exception::class.java) { BackupManager.restoreData(context,invalid) }
        assertEquals("{broken journal",journal.readText())
        val partial=File(context.cacheDir,"partial.json").apply { writeText("{\"werkbon_weeks\":{}}") }
        assertThrows(Exception::class.java) { BackupManager.restoreData(context,partial) }
        assertEquals("{broken journal",journal.readText())
        assertEquals("Keep old bytes",File(pending,"rollback/evidence.txt").readText())
    }

}
