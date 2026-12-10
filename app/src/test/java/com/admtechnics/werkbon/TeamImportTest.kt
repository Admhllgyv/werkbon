package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeamImportTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val worker = Worker("Deneme çalışanı", 20.0)
    private val project = Project("TEST-1", "Deneme projesi", "Test müşteri", "Groningen")
    private val state get() = Store.defaults().copy(workers = listOf(worker), projects = listOf(project), sentInvoices = emptyList())
    @Before fun seedSavedState() { Store.save(ctx, state) }

    @Test fun ownerCanEditRepeatedlyAndDeleteWithNoPortalAndNoGlobalCorrectionLock(){
        val raw=work("work-1")
        TeamImport.work(ctx,raw,worker,project)
        val date=TeamImport.date(raw.getString("workDate"))
        val key=TeamImport.weekKey(date)
        val old=WeekStore.load(ctx).getValue(key).single()
        val first=old.copy(end=old.end+15)
        val second=first.copy(pause=first.pause+5)
        kotlinx.coroutines.runBlocking{
            TeamCorrectionSync.changeFromWerkbon(ctx,TeamCorrectionSync.Located(date,old),first)
            TeamCorrectionSync.changeFromWerkbon(ctx,TeamCorrectionSync.Located(date,first),second)
            assertFalse(TeamCorrectionSync.pending(ctx))
            TeamCorrectionSync.requireFinancialStable(ctx)
            TeamCorrectionSync.changeFromWerkbon(ctx,TeamCorrectionSync.Located(date,second),null)
        }
        assertTrue(WeekStore.load(ctx)[key].orEmpty().isEmpty())
        assertFalse(TeamCorrectionSync.pending(ctx))
        assertTrue(TeamLocalWorkAuthority.decided(ctx,old.sourceId))
        assertTrue(old.sourceId in TeamLocalWorkAuthority.retired(ctx,"https://portal.example.test"))
        assertThrows(IllegalStateException::class.java){TeamImport.work(ctx,raw,worker,project)}
        TeamCorrectionSync.requireFinancialStable(ctx)
        assertTrue(TeamCorrectionSync.tryBeginTransfer(ctx))
        TeamCorrectionSync.endTransfer()
        TeamLocalWorkAuthority.validate(ctx)
    }

    @Test fun legacyPortalWaitIsArchivedWithoutUndoingAlreadySavedPhoneHours(){
        val raw=work("work-2")
        TeamImport.work(ctx,raw,worker,project)
        val date=TeamImport.date(raw.getString("workDate"))
        val key=TeamImport.weekKey(date)
        val original=WeekStore.load(ctx).getValue(key).single()
        val before=TeamCorrectionSync.Located(date,original)
        val after=before.copy(row=original.copy(end=original.end+10))
        TeamCorrectionSync.stageFromWerkbon(ctx,"https://portal.example.test",before,after)
        val journal=JSONObject(DataFiles.readText(ctx,TeamCorrectionSync.FILE)!!)
            .put("localFirst",true).put("deferredReason","worker-link")
        DataFiles.writeText(ctx,TeamCorrectionSync.FILE,journal.toString())
        TeamCorrectionSync.applyLocal(ctx,before,after)
        assertTrue(TeamCorrectionSync.pendingLocalSaved(ctx))
        assertTrue(TeamCorrectionSync.adoptLegacyForAuthority(ctx))
        assertFalse(TeamCorrectionSync.pending(ctx))
        assertEquals(listOf(after.row),WeekStore.load(ctx).getValue(key))
        assertTrue(TeamLocalWorkAuthority.decided(ctx,original.sourceId))
        assertTrue(TeamLocalWorkAuthority.retired(ctx,"https://portal.example.test").isEmpty())
        TeamCorrectionSync.requireFinancialStable(ctx)
        kotlinx.coroutines.runBlocking{TeamCorrectionSync.changeFromWerkbon(ctx,after,null)}
        assertTrue(original.sourceId in TeamLocalWorkAuthority.retired(ctx,"https://portal.example.test"))
    }

    @Test fun ownerAcceptsEditedSubmittedHoursLocallyWithoutPortalApprovalAndNeverReplays(){
        val raw=work("incoming-1",status="submitted")
        val date=TeamImport.date("2026-12-05")
        val url="https://portal.example.test"
        val draft=WorkEntry(0,TeamProjectKeys.label(project),worker.name,420,45,1065)
        val result=TeamLocalWorkAuthority.acceptIncoming(ctx,url,raw,date,draft)
        assertTrue(result.added)
        val row=WeekStore.load(ctx).getValue(result.weekKey).single()
        assertEquals(draft.copy(day=date.dayOfWeek.value-1,sourceId="team:incoming-1"),row)
        assertEquals(600,row.netMinutes())
        assertFalse(TeamLocalWorkAuthority.acceptIncoming(ctx,url,raw,date,draft.copy(end=1100)).added)
        assertEquals(listOf(row),WeekStore.load(ctx).getValue(result.weekKey))
        assertFalse(TeamCorrectionSync.pending(ctx))
        assertFalse(TeamReceiptCorrection.pending(ctx))
        TeamCorrectionSync.requireFinancialStable(ctx)
        assertFalse(TeamLocalWorkAuthority.matchesPortal(ctx,row.sourceId,"https://other.example.test"))
        TeamLocalWorkAuthority.change(ctx,TeamCorrectionSync.Located(date,row),null)
        assertTrue(row.sourceId in TeamLocalWorkAuthority.retired(ctx,url))
        assertThrows(IllegalStateException::class.java){TeamLocalWorkAuthority.acceptIncoming(ctx,url,raw,date,draft)}
        assertTrue(WeekStore.load(ctx)[result.weekKey].orEmpty().isEmpty())
    }

    @Test fun discardedIncomingAndManualHoursRemainIndependent(){
        val raw=work("incoming-2",status="submitted")
        val date=TeamImport.date(raw.getString("workDate"))
        val url="https://portal.example.test"
        val draft=WorkEntry(0,TeamProjectKeys.label(project),worker.name,420,45,945)
        TeamLocalWorkAuthority.discardIncoming(ctx,url,raw)
        assertTrue("team:incoming-2" in TeamLocalWorkAuthority.retired(ctx,url))
        assertThrows(IllegalStateException::class.java){TeamLocalWorkAuthority.acceptIncoming(ctx,url,raw,date,draft)}
        val manual=TeamLocalWorkAuthority.addManual(ctx,date,draft)
        assertEquals(listOf(draft.copy(day=date.dayOfWeek.value-1)),WeekStore.load(ctx).getValue(manual.weekKey))
        assertThrows(IllegalStateException::class.java){TeamLocalWorkAuthority.addManual(ctx,date,draft)}
        TeamCorrectionSync.requireFinancialStable(ctx)
    }

    @Test fun incomingInboxRetainsDownloadedRowsAcrossReadsAndIgnoresOldRevisions(){
        val url="https://portal.example.test"
        val first=work("inbox-a",status="submitted").put("workerId","worker-a").put("projectId","project-a").put("revision",2)
        val other=work("inbox-b",status="approved").put("workerId","worker-a").put("projectId","project-a").put("revision",1)
        fun response(vararg rows:JSONObject)=JSONObject().put("entries",org.json.JSONArray(rows.toList()))
        assertEquals(1,TeamWorkInbox.receive(ctx,url,response(first)))
        assertEquals(1,TeamWorkInbox.receive(ctx,url,response(other)))
        TeamWorkInbox.receive(ctx,url,response())
        TeamWorkInbox.receive(ctx,url,response(JSONObject(first.toString()).put("revision",1).put("end","15:00")))
        assertEquals(2,TeamWorkInbox.pending(ctx,url).size)
        assertEquals("17:00",TeamWorkInbox.pending(ctx,url).single{it.getString("id")=="inbox-a"}.getString("end"))
        assertTrue(TeamWorkInbox.pending(ctx,"https://other.example.test").isEmpty())
        assertNotNull(DataFiles.readText(ctx,TeamWorkInbox.FILE))
        TeamWorkInbox.validate(ctx)
        val row=TeamWorkInbox.pending(ctx,url).single{it.getString("id")=="inbox-a"}
        val date=TeamImport.date(row.getString("workDate"))
        TeamLocalWorkAuthority.acceptIncoming(ctx,url,row,date,WorkEntry(0,TeamProjectKeys.label(project),worker.name,420,45,945))
        assertEquals(listOf("inbox-b"),TeamWorkInbox.pending(ctx,url).map{it.getString("id")})
        TeamLocalWorkAuthority.discardIncoming(ctx,url,other)
        TeamWorkInbox.receive(ctx,url,response(first,other))
        assertTrue(TeamWorkInbox.pending(ctx,url).isEmpty())
        assertEquals(1,WeekStore.load(ctx).values.flatten().size)
        TeamCorrectionSync.requireFinancialStable(ctx)
    }

    @Test fun automaticPublicationRejectsEmptyOrIncompleteActiveCatalog() {
        val binding = TeamProjectKeys.Binding(TeamProjectKeys.legacy(project), "portal-project",
            project.code, project.name, project.customerName)
        val newProject = Project("TEST-2", "Second project", project.customerName)
        val partial = state.copy(projects = listOf(newProject))
        assertThrows(IllegalStateException::class.java) {
            TeamCatalogSync.catalogPayload(state.copy(projects = emptyList()), emptyList(), automatic = true)
        }
        assertThrows(IllegalStateException::class.java) {
            TeamCatalogSync.catalogPayload(partial, listOf(binding), automatic = true)
        }
        val archive = TeamCatalogSync.catalogPayload(state.copy(projects = listOf(project.copy(archived = true))),
            listOf(binding), automatic = true)
        assertFalse(archive.getJSONArray("projects").getJSONObject(0).getBoolean("active"))
        assertTrue(TeamCatalogSync.catalogPayload(partial, listOf(binding.copy(active = false)),
            automatic = true).getBoolean("automatic"))
    }

    private fun work(id: String = "work-1", date: String = "2026-12-04", status: String = "approved") = JSONObject()
        .put("id", id).put("status", status).put("workDate", date).put("start", "07:00").put("end", "17:00").put("breakMinutes", 30)
    private fun receipt(id: String) = JSONObject().put("id", id).put("status", "approved").put("confirmed", true)
        .put("receiptDate", "2026-12-04").put("amount", 42.8).put("ocrText", "TOTAAL 42,80")
    private fun photo(): ByteArray = ByteArrayOutputStream().use { out ->
        Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }

    @Test fun transferAndInvoiceMutuallyExcludeAndRevisionIsChecked() {
        assertTrue(TeamCorrectionSync.tryBeginTransfer(ctx))
        try {
            assertFalse(TeamCorrectionSync.tryBeginTransfer(ctx))
            assertThrows(IllegalStateException::class.java){TeamCorrectionSync.beginInvoice(ctx)}
            TeamCorrectionSync.requireManualWorkAllowed(ctx,null)
        }finally{TeamCorrectionSync.endTransfer()}
        val revision=WeekStore.changes.value
        TeamCorrectionSync.beginInvoice(ctx,revision)
        try{
            assertFalse(TeamCorrectionSync.tryBeginTransfer(ctx))
            assertThrows(IllegalStateException::class.java){TeamImport.work(ctx,work(),worker,project)}
            assertThrows(IllegalStateException::class.java){TeamCorrectionSync.requireManualWorkAllowed(ctx,null)}
        }finally{TeamCorrectionSync.endInvoice()}
        TeamImport.work(ctx,work(),worker,project)
        assertTrue(WeekStore.changes.value>revision)
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.beginInvoice(ctx,revision)}
    }

    @Test fun correctionReplacesExactSourceAcrossWeeksAndIsIdempotent() {
        val date=TeamImport.date("2026-12-04")
        val key=TeamImport.work(ctx,work(),worker,project).weekKey
        val before=TeamCorrectionSync.Located(date,WeekStore.load(ctx).getValue(key).single())
        val after=TeamCorrectionSync.Located(date.plusDays(3),before.row.copy(day=0,end=16*60))
        TeamCorrectionSync.applyLocal(ctx,before,after)
        TeamCorrectionSync.applyLocal(ctx,before,after)
        assertTrue(WeekStore.load(ctx).getValue(key).isEmpty())
        assertEquals(listOf(after.row),WeekStore.load(ctx).getValue(after.key))
        TeamCorrectionSync.applyLocal(ctx,after,null)
        TeamCorrectionSync.applyLocal(ctx,after,null)
        assertTrue(WeekStore.load(ctx).getValue(after.key).isEmpty())
    }

    @Test fun correctionRefusesChangedSource() {
        val key=TeamImport.work(ctx,work(),worker,project).weekKey
        val row=WeekStore.load(ctx).getValue(key).single()
        val date=TeamImport.date("2026-12-04")
        val old=TeamCorrectionSync.Located(date,row.copy(end=row.end-15))
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.applyLocal(ctx,old,null)}
        assertEquals(listOf(row),WeekStore.load(ctx).getValue(key))
    }

    @Test fun anUnfinishedCorrectionProtectsItsExactWorkAndLeavesUnrelatedManualWorkAvailable() {
        val date=TeamImport.date("2026-12-04")
        val source="team:work-1"
        val label=TeamProjectKeys.label(project)
        val original=JSONObject().put("id","work-1").put("revision",1).put("workDate",date.toString())
            .put("start","07:00").put("end","15:45").put("breakMinutes",45)
        val change=JSONObject().put("action","edit").put("revision",1).put("workDate",date.toString())
            .put("start","08:00").put("end","16:00").put("breakMinutes",45)
        val operation=JSONObject().put("id","operation-1").put("state","prepared").put("original",original).put("change",change)
        fun stored(start:Int,end:Int)=JSONObject().put("source",source).put("date",date.toString()).put("project",label)
            .put("worker",worker.name).put("start",start).put("end",end).put("pause",45)
        DataFiles.writeText(ctx,TeamCorrectionSync.FILE,JSONObject().put("version",1).put("url","https://example.test")
            .put("operation",operation).put("before",stored(420,945)).put("after",stored(480,960)).toString())
        val manual=WorkEntry(4,label,worker.name,900,0,990)
        assertThrows(IllegalStateException::class.java){
            TeamCorrectionSync.requireManualWorkAllowed(ctx,TeamCorrectionSync.Located(date,manual))
        }
        TeamCorrectionSync.requireManualWorkAllowed(ctx,TeamCorrectionSync.Located(date,manual.copy(worker="Another worker")))
        TeamCorrectionSync.requireManualWorkAllowed(ctx,TeamCorrectionSync.Located(date.plusDays(1),manual.copy(day=5)))
        TeamCorrectionSync.requireManualWorkAllowed(ctx,null)
        val week=TeamImport.weekKey(date)
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.requireWerkbonReadable(ctx,week,label)}
        TeamCorrectionSync.requireWerkbonReadable(ctx,week,"Another project")
    }

    @Test fun repeatedDownloadAfterLostAcknowledgmentDoesNotDuplicateOrOverwrite() {
        val first = TeamImport.work(ctx, work(), worker, project)
        assertTrue(first.added)
        val weeks = WeekStore.load(ctx).toMutableMap()
        weeks[first.weekKey] = weeks.getValue(first.weekKey).map { it.copy(end = 16 * 60) }
        WeekStore.save(ctx, weeks)
        val again = TeamImport.work(ctx, work(), worker, project)
        assertFalse(again.added)
        val saved = WeekStore.load(ctx).getValue(first.weekKey).single()
        assertEquals(16 * 60, saved.end)
        assertEquals("team:work-1", saved.sourceId)
    }

    @Test fun unattendedLegacyRetryRequiresExactExistingWork(){
        val first=TeamImport.work(ctx,work(),worker,project,requireExistingMatches=true)
        assertTrue(first.added)
        assertFalse(TeamImport.work(ctx,work(),worker,project,requireExistingMatches=true).added)
        val weeks=WeekStore.load(ctx).toMutableMap()
        weeks[first.weekKey]=weeks.getValue(first.weekKey).map{it.copy(end=16*60)}
        WeekStore.save(ctx,weeks)
        assertThrows(IllegalStateException::class.java){TeamImport.work(ctx,work(),worker,project,requireExistingMatches=true)}
        assertEquals(16*60,WeekStore.load(ctx).getValue(first.weekKey).single().end)
    }
    @Test fun automaticImportRecoversOnlyExactSourceAndNeverOverwritesLocalEdit() {
        val raw=work().put("automaticImport",true).put("revision",1)
        assertThrows(IllegalStateException::class.java) { TeamImport.automaticWork(ctx,raw,worker,project,false) }
        assertTrue(WeekStore.load(ctx).isEmpty())
        val first=TeamImport.automaticWork(ctx,raw,worker,project,true)
        assertTrue(first.added)
        assertFalse(TeamImport.automaticWork(ctx,raw,worker,project,false).added)
        val weeks=WeekStore.load(ctx).toMutableMap()
        weeks[first.weekKey]=weeks.getValue(first.weekKey).map { it.copy(end=16*60) }
        WeekStore.save(ctx,weeks)
        assertThrows(IllegalStateException::class.java) { TeamImport.automaticWork(ctx,raw,worker,project,false) }
        assertEquals(16*60,WeekStore.load(ctx).getValue(first.weekKey).single().end)
        WeekStore.save(ctx,emptyMap())
        assertThrows(IllegalStateException::class.java) { TeamImport.automaticWork(ctx,raw,worker,project,false) }
        assertTrue(WeekStore.load(ctx).isEmpty())
    }

    @Test fun actualDateUsesIsoWeekYearAcrossNewYear() {
        val imported = TeamImport.work(ctx, work(date = "2027-01-01"), worker, project)
        assertEquals("2026-W53", imported.weekKey)
        assertEquals(4, WeekStore.load(ctx).getValue(imported.weekKey).single().day)
    }

    @Test fun pendingEntryIsNeverAcceptedAndOverlapDoesNotAddSecondHours() {
        assertThrows(IllegalArgumentException::class.java) { TeamImport.work(ctx, work(status = "submitted"), worker, project) }
        assertTrue(WeekStore.load(ctx).isEmpty())
        TeamImport.work(ctx, work(), worker, project)
        assertThrows(IllegalStateException::class.java) { TeamImport.work(ctx, work(id = "work-2"), worker, project) }
        assertEquals(1, WeekStore.load(ctx).values.flatten().size)
    }

    @Test fun impossibleTimeNeverBecomesAnAcceptedRecord() {
        assertThrows(IllegalArgumentException::class.java) { TeamImport.work(ctx, work().put("end", "03:00"), worker, project) }
        assertThrows(IllegalArgumentException::class.java) { TeamImport.work(ctx, work().put("breakMinutes", 900), worker, project) }
        assertTrue(WeekStore.load(ctx).isEmpty())
    }

    @Test fun weekendWorkHasAVisibleDayAndReportDate() {
        val result = TeamImport.work(ctx, work(date = "2026-12-05"), worker, project)
        val row = WeekStore.load(ctx).getValue(result.weekKey).single()
        assertEquals(5, row.day)
        assertEquals("Cumartesi", dayTr[row.day])
        assertEquals("Zaterdag", dayNl[row.day])
        assertEquals("2026-12-05", reportWork(WeekStore.load(ctx)).single().date.toString())
    }

    @Test fun alreadyInvoicedWorkCannotBeSilentlyChangedByImport() {
        val billed = state.copy(sentInvoices = listOf(SentInvoice("TEST", "04/12/2026", "Test müşteri", "TEST-1 - Deneme projesi", 100.0,
            workYear = 2026, workWeek = 49, workProjectCode = "TEST-1")))
        Store.save(ctx, billed)
        assertThrows(IllegalStateException::class.java) { TeamImport.work(ctx, work(), worker, project) }
        assertTrue(WeekStore.load(ctx).isEmpty())
    }

    @Test fun mappingChangedAfterOpeningReviewIsCheckedAgainstLatestSavedState() {
        Store.save(ctx, state.copy(workers = emptyList()))
        assertThrows(IllegalArgumentException::class.java) { TeamImport.work(ctx, work(), worker, project) }
        Store.save(ctx, state.copy(projects = emptyList()))
        assertThrows(IllegalArgumentException::class.java) { TeamImport.work(ctx, work(), worker, project) }
        assertThrows(IllegalArgumentException::class.java) { TeamImport.receipt(ctx, receipt("r1"), project, "Parking", photo()) }
        assertTrue(WeekStore.load(ctx).isEmpty())
        assertTrue(ExpenseStore.load(ctx).isEmpty())
    }

    @Test fun differentReceiptsWithSameAmountRemainSeparateButRetryIsSafe() {
        val bytes = photo()
        val first = TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes)
        val second = TeamImport.receipt(ctx, receipt("r2"), project, "Parking", bytes)
        assertTrue(first.added); assertTrue(second.added)
        assertFalse(TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes).added)
        val expenses = ExpenseStore.load(ctx).values.flatten()
        assertEquals(2, expenses.size)
        assertEquals(setOf("team_r1", "team_r2"), expenses.map { it.id }.toSet())
        assertEquals("2026-12-04", expenses.first().receiptDate)
        assertTrue(expenses.all { File(receiptsDir(ctx), it.image).isFile })
    }

    @Test fun receiptReplayRejectsDifferentFinancialFieldsAndPreservesSavedRow() {
        val bytes = photo()
        val key = TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes).weekKey
        val before = ExpenseStore.load(ctx)
        assertThrows(IllegalStateException::class.java) {
            TeamImport.receipt(ctx, receipt("r1").put("amount", 43.8), project, "Parking", bytes)
        }
        assertThrows(IllegalStateException::class.java) {
            TeamImport.receipt(ctx, receipt("r1").put("receiptDate", "2026-12-05"), project, "Parking", bytes)
        }
        assertEquals(before, ExpenseStore.load(ctx))
        // Re-running OCR does not change the confirmed amount, category or original photo.
        val changed = before.getValue(key).single().copy(ocrText = "Local OCR annotation")
        ExpenseStore.save(ctx, mapOf(key to listOf(changed)))
        assertFalse(TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes).added)
        assertEquals(listOf(changed), ExpenseStore.load(ctx).getValue(key))
    }

    @Test fun receiptReplayRejectsDuplicateSourceAndMissingOrDifferentPhoto() {
        val bytes = photo()
        val key = TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes).weekKey
        val row = ExpenseStore.load(ctx).getValue(key).single()
        val original = File(receiptsDir(ctx), row.image)
        ExpenseStore.save(ctx, mapOf(key to listOf(row, row)))
        assertThrows(IllegalStateException::class.java) {
            TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes)
        }
        ExpenseStore.save(ctx, mapOf(key to listOf(row)))
        val different = bytes.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        original.writeBytes(different)
        assertThrows(IllegalStateException::class.java) {
            TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes)
        }
        assertArrayEquals(different, original.readBytes())
        assertTrue(original.delete())
        assertThrows(IllegalStateException::class.java) {
            TeamImport.receipt(ctx, receipt("r1"), project, "Parking", bytes)
        }
        assertFalse(original.exists())
        assertEquals(listOf(row), ExpenseStore.load(ctx).getValue(key))
    }

    @Test fun receiptImportCannotWriteWhileInvoiceIsInFlight() {
        TeamCorrectionSync.beginInvoice(ctx)
        try {
            assertThrows(IllegalStateException::class.java) {
                TeamImport.receipt(ctx, receipt("r1"), project, "Parking", photo())
            }
            assertTrue(ExpenseStore.load(ctx).isEmpty())
        } finally {
            TeamCorrectionSync.endInvoice()
        }
        assertTrue(TeamImport.receipt(ctx, receipt("r1"), project, "Parking", photo()).added)
    }

    @Test fun receiptCorrectionQueueSurvivesDiskAndProtectsLedgerWithoutDeletingOriginal() {
        val id="a".repeat(32)
        val bytes=photo()
        val key=TeamImport.receipt(ctx,receipt(id),project,"Parking",bytes).weekKey
        val row=ExpenseStore.load(ctx).getValue(key).single()
        val located=TeamReceiptCorrection.Located(TeamImport.date(row.receiptDate),row)
        val after=row.copy(amount=45.12,receiptDate="2026-12-07")
        TeamReceiptCorrection.stage(ctx,"https://team.example.test",located,after)
        TeamReceiptCorrection.validate(ctx)
        assertTrue(TeamReceiptCorrection.pending(ctx))
        assertTrue(TeamReceiptCorrection.affects(ctx,key,row.project))
        assertTrue(TeamReceiptCorrection.affects(ctx,TeamImport.weekKey(TeamImport.date(after.receiptDate)),row.project))
        assertTrue(TeamReceiptCorrection.canDiscardQueued(ctx))
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.beginInvoice(ctx)}
        assertThrows(IllegalStateException::class.java){TeamCorrectionSync.requireInvoiceRestoreSafe(ctx)}
        assertThrows(IllegalStateException::class.java){TeamImport.receipt(ctx,receipt(id),project,"Parking",bytes)}
        assertEquals(listOf(row),ExpenseStore.load(ctx).getValue(key))
        assertArrayEquals(bytes,File(receiptsDir(ctx),row.image).readBytes())
        val zip=File(ctx.cacheDir,"receipt-queued.zip")
        BackupArchive.create(ctx,zip,"test",1)
        ZipFile(zip).use{archive->assertTrue(archive.entries().asSequence().any{it.name.endsWith(TeamReceiptCorrection.FILE)})}
        TeamReceiptCorrection.discardQueued(ctx)
        assertFalse(TeamReceiptCorrection.pending(ctx))
        assertFalse(TeamImport.receipt(ctx,receipt(id),project,"Parking",bytes).added)
        assertArrayEquals(bytes,File(receiptsDir(ctx),row.image).readBytes())
    }

    @Test fun legacyReceiptIdsRemainLocalAndCanonicalIdsUsePortalProtocol() {
        assertTrue(TeamReceiptCorrection.isPortalSource("team_"+"a".repeat(32)))
        for(id in listOf("team_approved_123","team_old/submission","team_123","manual-id","team_"+"A".repeat(32)))
            assertFalse(TeamReceiptCorrection.isPortalSource(id))
    }

    @Test fun sentReceiptAbandonmentIsPersistedAndCannotBeDiscardedAfterLocalChange() {
        val id="c".repeat(32)
        val key=TeamImport.receipt(ctx,receipt(id),project,"Parking",photo()).weekKey
        val row=ExpenseStore.load(ctx).getValue(key).single()
        val loc=TeamReceiptCorrection.Located(TeamImport.date(row.receiptDate),row)
        TeamReceiptCorrection.stage(ctx,"https://team.example.test",loc,row.copy(amount=41.25))
        val root=JSONObject(DataFiles.readText(ctx,TeamReceiptCorrection.FILE)!!)
        val pending=root.getJSONObject("pending")
        val projectId="d".repeat(32)
        pending.put("workerId","e".repeat(32)).put("oldProjectId",projectId)
            .put("request",JSONObject().put("revision",2).put("photoSha256",pending.getString("photoHash"))
                .put("action","edit").put("reason","").put("projectId",projectId)
                .put("amount",41.25).put("receiptDate",row.receiptDate).put("category",row.category))
        DataFiles.writeText(ctx,TeamReceiptCorrection.FILE,root.toString())
        assertFalse(TeamReceiptCorrection.canDiscardQueued(ctx))
        assertTrue(TeamReceiptCorrection.canAbandon(ctx))
        TeamReceiptCorrection.stageAbandon(ctx)
        TeamReceiptCorrection.validate(ctx)
        val persisted=JSONObject(DataFiles.readText(ctx,TeamReceiptCorrection.FILE)!!)
        assertTrue(persisted.getJSONObject("pending").getBoolean("abandoning"))
        assertTrue(TeamReceiptCorrection.pending(ctx))
        assertEquals(listOf(row),ExpenseStore.load(ctx).getValue(key))
        ExpenseStore.save(ctx,mapOf(key to listOf(row.copy(amount=41.25))))
        assertFalse(TeamReceiptCorrection.canAbandon(ctx))
        assertThrows(IllegalStateException::class.java){TeamReceiptCorrection.stageAbandon(ctx)}
        assertTrue(TeamReceiptCorrection.pending(ctx))
    }

    @Test fun receiptCorrectionRejectsChangedSourceAndReplacementPhoto() {
        val id="b".repeat(32)
        val key=TeamImport.receipt(ctx,receipt(id),project,"Parking",photo()).weekKey
        val row=ExpenseStore.load(ctx).getValue(key).single()
        val loc=TeamReceiptCorrection.Located(TeamImport.date(row.receiptDate),row)
        assertThrows(IllegalArgumentException::class.java){
            TeamReceiptCorrection.stage(ctx,"https://team.example.test",loc,row.copy(image="different.jpg"))
        }
        ExpenseStore.save(ctx,mapOf(key to listOf(row.copy(amount=51.0))))
        assertThrows(IllegalStateException::class.java){
            TeamReceiptCorrection.stage(ctx,"https://team.example.test",loc,null)
        }
        assertFalse(TeamReceiptCorrection.pending(ctx))
        assertEquals(51.0,ExpenseStore.load(ctx).getValue(key).single().amount,0.0)
    }

    @Test fun unconfirmedReceiptOrBadImageNeverBecomesAnExpense() {
        assertThrows(IllegalArgumentException::class.java) { TeamImport.receipt(ctx, receipt("r1").put("confirmed", false), project, "Parking", photo()) }
        assertThrows(IllegalArgumentException::class.java) { TeamImport.receipt(ctx, receipt("r2"), project, "Parking", "not an image".toByteArray()) }
        assertTrue(ExpenseStore.load(ctx).isEmpty())
    }

    @Test fun backupKeepsSourceIdentityForReplayAfterRestore() {
        Store.save(ctx, state)
        TeamImport.work(ctx, work(), worker, project)
        val backup = File(ctx.cacheDir, "team-roundtrip.zip")
        BackupArchive.create(ctx, backup, "test", 1)
        ZipFile(backup).use { zip ->
            val rows = JSONObject(zip.getInputStream(zip.getEntry("payload/werkbon_weeks.json")).bufferedReader().use { it.readText() })
            assertEquals("team:work-1", rows.getJSONArray("2026-W49").getJSONObject(0).getString("sourceId"))
        }
    }

    @Test fun catalogPayloadKeepsWorkOnDistinctProjectsSharingReference() {
        val second=project.copy(name="Second site",city="Other city")
        val current=state.copy(projects=listOf(project,second))
        Store.save(ctx,current)
        WeekStore.save(ctx,mapOf("2026-W49" to listOf(
            WorkEntry(0,TeamProjectKeys.label(project),worker.name,420,45,945,"test-a"),
            WorkEntry(1,TeamProjectKeys.label(second),worker.name,420,45,945,"test-b")
        )))
        val users=listOf(JSONObject().put("id","account-a").put("active",true))
        val payload=TeamCatalogSync.payload(ctx,current,users,mapOf(worker.name to "account-a"))
        val projects=payload.getJSONArray("projects")
        val rows=payload.getJSONArray("work")
        assertEquals(2,projects.length());assertEquals(2,rows.length())
        val keyByName=(0 until projects.length()).associate {
            val p=projects.getJSONObject(it);p.getString("name") to p.getString("sourceKey")
        }
        assertNotEquals(keyByName[project.name],keyByName[second.name])
        assertEquals(keyByName[project.name],rows.getJSONObject(0).getString("projectKey"))
        assertEquals(keyByName[second.name],rows.getJSONObject(1).getString("projectKey"))
        assertTrue(payload.getBoolean("strictProjectIdentity"))
        val connection=TeamConnection("https://team.example.test","fake","test")
        val remote=JSONObject().put("projectId","remote-second").put("projectCode",second.code).put("projectName",second.name)
        assertEquals(second,TeamWorkSync.project(ctx,connection,remote,current))
        assertNull(TeamWorkSync.project(ctx,connection,remote.put("projectName","Unknown"),current))
    }

    @Test fun credentialsCannotBeSentToInsecureOrRedirectStyleInput() {
        listOf("http://example.test", "https://user:pass@example.test", "https://example.test/?token=secret", "https://example.test/#other", "https://example.test/path").forEach {
            assertThrows(IllegalArgumentException::class.java) { TeamApi.normalizeUrl(it) }
        }
        assertEquals("https://example.test", TeamApi.normalizeUrl("https://example.test/"))
        assertThrows(IllegalArgumentException::class.java) { TeamApi.id("../other") }
    }
}
