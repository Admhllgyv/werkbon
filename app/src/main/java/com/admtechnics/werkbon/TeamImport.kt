package com.admtechnics.werkbon

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.IsoFields

/** Each accepted record and its source ID commit together in one existing AtomicFile. */
internal object TeamImport {
    data class Result(val added: Boolean, val weekKey: String)
    fun date(value: String): LocalDate {
        val date = runCatching { LocalDate.parse(value) }.getOrNull()
            ?: throw IllegalArgumentException("İş günü okunamadı. Kaydı ekip sayfasında düzeltin.")
        require(date.year in 2020..2100) { "İş günü geçersiz." }
        return date
    }
    fun weekKey(date: LocalDate): String = "${date.get(IsoFields.WEEK_BASED_YEAR)}-W${date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"
    internal fun minutes(value: String): Int {
        require(Regex("\\d{2}:\\d{2}").matches(value)) { "Saat biçimi HH:mm olmalı." }
        val time = runCatching { LocalTime.parse(value) }.getOrNull() ?: throw IllegalArgumentException("Saat geçersiz.")
        return time.hour * 60 + time.minute
    }
    internal fun projectLabel(state: AppState, project: Project): String {
        require(state.projects.count { it == project } == 1) { "Yerel proje eşleşmesi belirsiz." }
        val label = "${project.code} - ${project.name}"
        require(state.projects.count { "${it.code} - ${it.name}" == label } == 1) { "Aynı kod ve adlı iki proje var; önce proje kayıtlarını ayırın." }
        return label
    }
    internal fun checkInvoice(state: AppState, project: String, date: LocalDate) {
        val year = date.get(IsoFields.WEEK_BASED_YEAR)
        val week = date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        // Historical invoice identity still matters if its customer was later renamed or removed.
        val historicalMatch = state.billingInvoices.firstOrNull { invoice ->
            val period = Regex("^(\\d{4})W(\\d{1,2})-").find(invoice.invoiceNumber)
            val invoiceYear = invoice.workYear.takeIf { it > 0 } ?: period?.groupValues?.get(1)?.toIntOrNull()
            val invoiceWeek = invoice.workWeek.takeIf { it > 0 } ?: period?.groupValues?.get(2)?.toIntOrNull()
            invoiceYear == year && invoiceWeek == week && invoice.projectName.trim().equals(project.trim(), true)
        }
        val blocking = BillitManager.duplicateWork(state, project, year, week) ?: historicalMatch
        if(blocking!=null){
            val route=if(SandboxInvoiceWithdrawal.available(state,blocking))
                " Billit Sandbox’tan kaldırdıysanız Ayarlar → Billit entegrasyonu → Test kayıtları bölümünde faturayı doğrulayın."
            else " Değişiklik için önce fatura kaydını kontrol edin."
            error("Bu proje ve hafta için fatura kaydı var: ${blocking.invoiceNumber}."+route)
        }
    }
    /** Read-only check before approval; import repeats every check under its own lock. */
    fun checkPendingWork(ctx: Context, raw: JSONObject, worker: Worker, project: Project) = DataFiles.withLock {
        val state = Store.load(ctx)
        require(state.workers.count { it.name == worker.name } == 1) { "Yerel çalışan eşleşmesi belirsiz." }
        val date = date(raw.getString("workDate"))
        val label = projectLabel(state, project)
        val start = minutes(raw.getString("start")); val end = minutes(raw.getString("end")); val pause = raw.getInt("breakMinutes")
        require(end > start && pause >= 0 && pause < end-start) { "Başlangıç, bitiş veya mola geçersiz." }
        checkInvoice(state,label,date)
        val rows=WeekStore.load(ctx)[weekKey(date)].orEmpty()
        val conflict=rows.firstOrNull { it.day==date.dayOfWeek.value-1 && it.worker==worker.name && it.start<end && start<it.end }
        check(conflict==null) { "Telefonda aynı çalışanın çakışan kaydı var. Onaydan önce Werkbon kaydını kontrol edin." }
    }
    /** Automatic claims may retry ACK only against an exact, uniquely persisted source. */
    fun automaticWork(ctx:Context,raw:JSONObject,worker:Worker,project:Project,allowInsert:Boolean):Result = DataFiles.withLock {
        require(raw.optBoolean("automaticImport")&&raw.optString("status") in setOf("approved","imported")) { "Otomatik aktarım kaydı hazır değil." }
        val state=Store.load(ctx)
        require(state.workers.count { it.name==worker.name }==1) { "Yerel çalışan eşleşmesi belirsiz." }
        val date=date(raw.getString("workDate"))
        val key=weekKey(date)
        val label=projectLabel(state,project)
        val source="team:${TeamApi.id(raw.getString("id"))}"
        val start=minutes(raw.getString("start"));val end=minutes(raw.getString("end"));val pause=raw.getInt("breakMinutes")
        require(end>start&&pause>=0&&pause<end-start) { "Çalışma saati geçersiz." }
        val wanted=WorkEntry(date.dayOfWeek.value-1,label,worker.name,start,pause,end,source)
        val existing=WeekStore.load(ctx).flatMap { (week,rows)-> rows.filter { it.sourceId==source }.map { week to it } }
        if(TeamLocalWorkAuthority.decided(ctx,source)){
            check(existing.size==1){"Bu gönderim APK'da silindi; tekrar aktarılmaz."}
            return@withLock Result(false,existing.single().first)
        }
        if(existing.isNotEmpty()){
            check(existing.size==1&&existing.single().first==key&&existing.single().second.let { saved ->
                resolveProject(state,saved.project)==project&&saved.copy(project=label)==wanted
            }) {
                "Bu kaynak telefonda değiştirilmiş. Otomatik aktarım üzerine yazmaz; Ekip kaydını kontrol edin."
            }
            return@withLock Result(false,key)
        }
        check(allowInsert&&raw.getString("status")=="approved") {
            "Önceki aktarımın telefondaki sonucu belirsiz. Kaydı kontrol edip Aktarım bölümünden açıkça tekrar işleyin."
        }
        work(ctx,raw,worker,project)
    }
    fun work(ctx: Context, raw: JSONObject, worker: Worker, project: Project,requireExistingMatches:Boolean=false): Result = DataFiles.withLock {
        TeamCorrectionSync.requireWorkWriteAllowed(ctx)
        require(raw.getString("status") in setOf("approved", "imported")) { "Yalnızca onaylanmış kayıtlar içeri alınır." }
        val source = "team:${TeamApi.id(raw.getString("id"))}"
        val weeks = WeekStore.load(ctx).toMutableMap()
        if(TeamLocalWorkAuthority.decided(ctx,source)){
            val found=weeks.entries.singleOrNull{(_,rows)->rows.any{it.sourceId==source}}
            check(found!=null){"Bu gönderim APK'da silindi; tekrar aktarılmaz."}
            return@withLock Result(false,found.key)
        }
        val existing = weeks.entries.firstOrNull { (_, rows) -> rows.any { it.sourceId == source } }
        if(existing!=null){
            if(requireExistingMatches){
                val date=date(raw.getString("workDate"))
                val state=Store.load(ctx)
                val expected=WorkEntry(date.dayOfWeek.value-1,projectLabel(state,project),worker.name,minutes(raw.getString("start")),raw.getInt("breakMinutes"),minutes(raw.getString("end")),source)
                val found=weeks.flatMap{(key,rows)->rows.filter{it.sourceId==source}.map{key to it}}
                check(found.singleOrNull()?.let { (key,saved) ->
                    key==weekKey(date)&&resolveProject(state,saved.project)==project&&saved.copy(project=expected.project)==expected
                }==true){"Telefondaki kaynak kayıt farklı. Otomatik aktarım veya onay işareti gönderilmedi."}
            }
            return@withLock Result(false,existing.key)
        }
        val state = Store.load(ctx)
        require(state.workers.count { it.name == worker.name } == 1) { "Yerel çalışan eşleşmesi belirsiz." }
        val date = date(raw.getString("workDate")); val key = weekKey(date); val day = date.dayOfWeek.value - 1
        val label = projectLabel(state, project)
        val start = minutes(raw.getString("start")); val end = minutes(raw.getString("end")); val pause = raw.getInt("breakMinutes")
        require(end > start && pause >= 0 && pause < end - start) { "Başlangıç, bitiş veya mola geçersiz. Geceyi aşan çalışma iki güne ayrılmalıdır." }
        checkInvoice(state, label, date)
        val old = weeks[key].orEmpty()
        check(old.none { it.day == day && it.worker == worker.name && it.start < end && start < it.end }) {
            "${worker.name} için bu saatlerde zaten kayıt var. Çift yazılmaması için aktarım durduruldu; mevcut satırı kontrol edin."
        }
        weeks[key] = old + WorkEntry(day, label, worker.name, start, pause, end, source)
        WeekStore.save(ctx, weeks)
        Result(true, key)
    }
    internal fun preserveReceiptPhoto(ctx:Context,filename:String,photo:ByteArray)=DataFiles.withLock {
        val target=DataFiles.resolve(ctx,"receipts/$filename")
        check(ExpenseStore.load(ctx).values.flatten().none{it.image==filename}){
            "Fiş fotoğrafı başka bir yerel gider kaydına bağlı."
        }
        // Recover an interrupted atomic image write before comparing it.
        val backup=java.io.File(target.path+".bak")
        if(target.exists()||backup.exists()){
            val existing=android.util.AtomicFile(target).openRead().use{input->
                check(target.length()==photo.size.toLong()){"Aynı adlı farklı fiş fotoğrafı korunuyor."}
                input.readBytes()
            }
            check(existing.contentEquals(photo)){"Aynı adlı farklı fiş fotoğrafı korunuyor."}
        }else DataFiles.write(ctx,"receipts/$filename"){it.write(photo)}
    }
    internal fun receiptPhotoExtension(photo:ByteArray):String {
        require(photo.isNotEmpty() && photo.size <= 8 * 1024 * 1024) { "Fiş görselinin boyutu geçersiz." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(photo, 0, photo.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 30_000_000) { "Fiş görseli açılamadı veya çok büyük." }
        return when (bounds.outMimeType) { "image/png" -> "png"; "image/webp" -> "webp"; "image/jpeg" -> "jpg"; else -> error("Desteklenmeyen fiş görseli.") }
    }
    fun receipt(ctx: Context, raw: JSONObject, project: Project, category: String, photo: ByteArray): Result = DataFiles.withLock {
        TeamCorrectionSync.requireWorkWriteAllowed(ctx)
        require(raw.getString("status") in setOf("approved", "imported") && raw.optBoolean("confirmed")) { "Fişin tutar ve tarihi önce doğrulanmalı ve onaylanmalı." }
        val id = "team_${TeamApi.id(raw.getString("id"))}"
        TeamReceiptCorrection.requireImportAllowed(ctx,id)
        val weeks = ExpenseStore.load(ctx).toMutableMap()
        val state = Store.load(ctx)
        val date = date(raw.getString("receiptDate")); val key = weekKey(date)
        val amount = raw.getDouble("amount")
        require(amount.isFinite() && amount > 0 && amount <= 1_000_000) { "Fiş tutarı geçersiz." }
        require(category in state.categories) { "Geçerli bir yerel gider kategorisi seçin." }
        val label = projectLabel(state, project)
        val extension = receiptPhotoExtension(photo)
        val filename = "$id.$extension"
        val wanted = Expense(id, date.dayOfWeek.value - 1, label, category, amount, filename,
            receiptDate = date.toString(), ocrText = raw.optString("ocrText"))
        // A retry can acknowledge only the exact existing financial row and original image.
        // Local OCR annotations can be reread; they are not the confirmed financial fields.
        val existing = weeks.flatMap { (week, rows) -> rows.filter { it.id == id }.map { week to it } }
        if (existing.isNotEmpty()) {
            check(existing.size == 1 && existing.single().first == key &&
                existing.single().second.copy(ocrText = wanted.ocrText) == wanted) {
                "Telefondaki fiş farklı veya birden fazla kez kayıtlı. Aktarım onayı gönderilmedi; mevcut fişi kontrol edin."
            }
            val savedPhoto = DataFiles.resolve(ctx, "receipts/$filename")
            check(savedPhoto.isFile && savedPhoto.length() == photo.size.toLong() &&
                savedPhoto.readBytes().contentEquals(photo)) {
                "Telefondaki fiş görseli eksik veya farklı. Aktarım onayı gönderilmedi; mevcut görsel korundu."
            }
            return@withLock Result(false, key)
        }
        // Protect both issued invoices and a persisted, unresolved Billit send.
        TeamCorrectionSync.checkLedgerInvoice(ctx, state, label, date)
        // A crash can leave an orphan image, never a financial row pointing to a partial image.
        // Never overwrite another image even when an older archive omitted its expense row.
        preserveReceiptPhoto(ctx,filename,photo)
        weeks[key] = weeks[key].orEmpty() + wanted
        ExpenseStore.save(ctx, weeks)
        Result(true, key)
    }
}
