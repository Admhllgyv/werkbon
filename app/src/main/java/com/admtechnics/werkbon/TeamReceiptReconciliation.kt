package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.IsoFields

/** Read-only comparison: the APK remains authoritative. Never repair, ACK or
 * import by matching an amount, date, label, OCR text, or approximate identity. */
internal object TeamReceiptReconciliation {
    enum class Kind(val label:String) {
        MATCH("Eşleşiyor"),
        WAITING("Portalda bekliyor"),
        CANCELLED("İptal edilmiş · telefonda yok"),
        MISSING_LOCAL("Telefonda eksik"),
        MISSING_REMOTE("Portalda bulunamadı"),
        DIFFERENT("Bilgiler farklı"),
        CANCELLED_LOCAL("İptal edilmiş fiş telefonda var"),
        PENDING("Yarım kalan portal düzeltmesi"),
        DUPLICATE("Telefonda çift kayıt"),
        LEGACY("Eski kaynak kimliği · doğrulanamadı");
        val issue get()=this !in setOf(MATCH,WAITING,CANCELLED)
    }
    data class RecoveryCandidate(val id:String,val revision:Int,val date:LocalDate,val cents:Long,val category:String,
        val binding:TeamProjectKeys.Binding,val photoSha256:String) {
        val label get()="${binding.code} - ${binding.name}"
        val summary get()="${date} · ${label} · ${category} · ${money(cents/100.0)}"
    }
    data class CancellationCandidate(val remote:RecoveryCandidate,val before:TeamReceiptCorrection.Located) {
        val summary get()=remote.summary
    }
    data class EditCandidate(val remote:RecoveryCandidate,val before:TeamReceiptCorrection.Located){
        val summary get()=remote.summary
    }
    data class Finding(val id:String,val kind:Kind,val local:String?,val remote:String?,val detail:String,
        val recovery:RecoveryCandidate?=null,val cancellation:CancellationCandidate?=null,val edit:EditCandidate?=null)
    data class Report(val findings:List<Finding>,val manualCount:Int,val pendingLocal:Boolean) {
        val issues get()=findings.filter{it.kind.issue}
        val matched get()=findings.count{it.kind==Kind.MATCH}
        val waiting get()=findings.count{it.kind==Kind.WAITING}
        val cancelled get()=findings.count{it.kind==Kind.CANCELLED}
    }
    private data class Local(val week:String,val row:Expense)
    private fun JSONObject.nullString(key:String):String?=if(isNull(key))null else getString(key)
    private fun cents(amount:Double):Long?=runCatching{
        require(amount.isFinite()&&amount>0&&amount<=1_000_000)
        BigDecimal.valueOf(amount).movePointRight(2).longValueExact()
    }.getOrNull()
    private fun hash(ctx:Context,image:String):String?=runCatching {
        require(image.matches(Regex("[A-Za-z0-9_.-]+"))&&image !in listOf(".",".."))
        val file=DataFiles.resolve(ctx,"receipts/$image")
        require(file.isFile&&file.length() in 1L..8L*1024*1024)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->
            val buffer=ByteArray(8192)
            while(true){val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
        }
        digest.digest().joinToString(""){"%02x".format(it.toInt() and 0xff)}
    }.getOrNull()
    private fun localText(l:Local):String =
        listOf(l.row.project,l.row.receiptDate.ifBlank{l.week},l.row.category,money(l.row.amount)).joinToString(" · ")
    private fun remoteText(r:JSONObject):String =
        listOfNotNull(r.nullString("projectLabel"),r.nullString("receiptDate"),r.getString("category").takeIf{it.isNotBlank()},
            if(r.isNull("amountCents"))null else money(r.getLong("amountCents")/100.0)).joinToString(" · ")
            .ifBlank{"Fiş bilgisi henüz tamamlanmamış"}
    suspend fun load(ctx:Context,session:TeamConnection):Report=withContext(Dispatchers.IO){
        check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}
        val remote=TeamApi(session).json("/api/admin/receipts/reconciliation")
        DataFiles.withLock {
            check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}
            compare(ctx,remote)
        }
    }
    internal fun candidate(row:JSONObject,status:String="imported"):RecoveryCandidate {
        val id=row.getString("id")
        require(id.matches(Regex("[a-f0-9]{32}")))
        require(status in setOf("imported","cancelled"))
        check(row.getString("status")==status&&row.getBoolean("confirmed")&&!row.getBoolean("correctionPending")){
            "Fiş artık kesinleşmiş aktarılmış kayıt değil."
        }
        val revision=row.getInt("revision");require(revision>=1)
        val date=TeamImport.date(row.getString("receiptDate"))
        val cents=row.getLong("amountCents");require(cents in 1L..100_000_000L)
        val category=row.getString("category");require(category.isNotBlank()&&category.length<=100)
        val binding=TeamProjectKeys.parse(org.json.JSONArray().put(row.getJSONObject("binding"))).single()
        require(binding.key.matches(Regex("[a-f0-9]{64}"))&&binding.projectId.matches(Regex("[a-f0-9]{32}"))&&binding.projectId==row.getString("projectId"))
        val photo=row.getString("photoSha256")
        require(photo.matches(Regex("[a-f0-9]{64}"))&&row.getBoolean("originalAvailable")){"Portalın doğrulanabilir fiş görseli eksik."}
        return RecoveryCandidate(id,revision,date,cents,category,binding,photo)
    }
    private fun exact(payload:JSONObject,id:String,status:String="imported"):RecoveryCandidate {
        check(payload.getInt("version")==1&&payload.getBoolean("complete")){"Kesin fiş bilgisi alınamadı."}
        val rows=payload.getJSONArray("receipts")
        check(rows.length()==1)
        return candidate(rows.getJSONObject(0),status).also{check(it.id==id){"Sunucu farklı fiş döndürdü."}}
    }
    /** Recovery is a local insert only, authorized for exactly the previewed missing
     * source. A second metadata read after downloading rejects intervening portal
     * edits. Nothing is posted to the portal and the restore gate stays paused. */
    suspend fun restoreMissing(ctx:Context,session:TeamConnection,expected:RecoveryCandidate):String {
        val api=TeamApi(session)
        return restoreMissingUsing(ctx,expected,
            requireCurrent={check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}},
            read={api.json("/api/admin/receipts/${expected.id}/reconciliation")},
            image={api.image(expected.id)})
    }
    internal suspend fun restoreMissingUsing(ctx:Context,expected:RecoveryCandidate,requireCurrent:()->Unit,
        read:suspend ()->JSONObject,image:suspend ()->ByteArray):String=withContext(Dispatchers.IO){
        DataFiles.withLock{requireCurrent();checkMissing(ctx,expected)}
        val first=exact(read(),expected.id)
        check(first==expected){"Fiş bilgisi değişti. Önce karşılaştırmayı yenileyin."}
        val bytes=image()
        val actual=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 0xff)}
        check(actual==expected.photoSha256){"Fiş fotoğrafı sunucu özetiyle uyuşmuyor."}
        val extension=TeamImport.receiptPhotoExtension(bytes)
        check(exact(read(),expected.id)==expected){"Fotoğraf alınırken fiş değişti. Kayıt eklenmedi."}
        DataFiles.withLock {
            requireCurrent()
            val project=checkMissing(ctx,expected)
            val id="team_${expected.id}"
            val file="$id.$extension"
            val key=TeamImport.weekKey(expected.date)
            val wanted=Expense(id,expected.date.dayOfWeek.value-1,TeamProjectKeys.label(project),expected.category,
                expected.cents/100.0,file,expected.date.toString())
            TeamImport.preserveReceiptPhoto(ctx,file,bytes)
            val weeks=ExpenseStore.load(ctx).toMutableMap()
            weeks[key]=(weeks[key].orEmpty()+wanted).sortedBy{it.day}
            ExpenseStore.save(ctx,weeks)
            key
        }
    }
    private fun checkMissing(ctx:Context,c:RecoveryCandidate):Project {
        TeamReceiptCorrection.requireMissingRestoreAllowed(ctx,"team_${c.id}")
        TeamCorrectionSync.requireFinancialStable(ctx)
        TeamRestoreGate.requireIdle()
        BillitInvoiceJournal.requireClear(ctx)
        val state=Store.load(ctx)
        val project=state.projects.singleOrNull{TeamProjectKeys.matches(it,c.binding)}
            ?:error("Kesin yerel proje eşleşmesi yok. Fiş eklenmedi.")
        val label=TeamImport.projectLabel(state,project)
        check(c.category in state.categories){"Portal kategorisi telefonda bulunamadı."}
        check(ExpenseStore.load(ctx).values.flatten().none{it.id=="team_${c.id}"}){
            "Fiş artık telefonda var. Mevcut satır değiştirilmedi."
        }
        protectPeriod(ctx,state,project,c.date)
        return project
    }
    private fun protectPeriod(ctx:Context,state:AppState,project:Project,date:LocalDate) {
        val label=TeamProjectKeys.label(project)
        TeamCorrectionSync.checkLedgerInvoice(ctx,state,label,date)
        val year=date.get(IsoFields.WEEK_BASED_YEAR);val week=date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        // The recovered ledger must not silently change a period with existing
        // generated or financial evidence. A reviewed revision is a separate workflow.
        check(state.proformas.none{it.year==year&&it.week==week&&
            (it.projectName.equals(label,true)||it.projectName.equals(project.code,true)||it.projectName.equals(project.name,true))}&&
            DocumentStore.load(ctx).none{it.year==year&&it.week==week&&
                (it.projectCode.equals(project.code,true)||it.projectLabel.equals(label,true))}){
            "Bu proje ve hafta için belge geçmişi var. Önce belge düzeltmesini değerlendirin."
        }
    }
    private fun exactCancelledLocal(ctx:Context,c:RecoveryCandidate,local:Local):CancellationCandidate {
        require(c.revision>=2)
        val row=local.row
        val project=Store.load(ctx).projects.singleOrNull{TeamProjectKeys.label(it)==row.project&&TeamProjectKeys.matches(it,c.binding)}
            ?:error("Fişin eski proje bağlantısı farklı.")
        TeamImport.projectLabel(Store.load(ctx),project)
        check(row.id=="team_${c.id}"&&row.receiptDate==c.date.toString()&&
            local.week==TeamImport.weekKey(c.date)&&row.day==c.date.dayOfWeek.value-1&&
            cents(row.amount)==c.cents&&row.category==c.category&&hash(ctx,row.image)==c.photoSha256){
            "Eski fişin tutarı, tarihi, kategorisi veya fotoğrafı farklı."
        }
        return CancellationCandidate(c,TeamReceiptCorrection.Located(c.date,row))
    }
    private fun checkCancelledLocal(ctx:Context,expected:CancellationCandidate) {
        check(TeamRestoreGate.paused(ctx)){"Bu işlem yalnız geri yükleme sonrası kullanılabilir."}
        TeamCorrectionSync.requireFinancialStable(ctx)
        TeamRestoreGate.requireIdle()
        BillitInvoiceJournal.requireClear(ctx)
        val c=expected.remote
        val candidates=ExpenseStore.load(ctx).flatMap{(key,rows)->rows.filter{it.id==expected.before.row.id}.map{Local(key,it)}}
        val local=candidates.singleOrNull()?:error("Fiş artık yok veya tekrarlı. Önce listeyi yenileyin.")
        check(exactCancelledLocal(ctx,c,local)==expected){"Telefondaki eski fiş değişti."}
        val state=Store.load(ctx)
        val project=state.projects.single{TeamProjectKeys.label(it)==local.row.project}
        protectPeriod(ctx,state,project,c.date)
    }
    private fun verifyCancellation(result:JSONObject,c:RecoveryCandidate):String {
        val op=result.getJSONObject("correction")
        val operationId=op.getString("id")
        require(operationId.matches(Regex("[a-f0-9]{32}")))
        val old=op.getJSONObject("original");val change=op.getJSONObject("change")
        val row=result.getJSONObject("receipt")
        check(op.getString("state")=="completed"&&change.getString("action")=="cancel"&&
            change.getInt("revision")==c.revision-1&&old.getInt("revision")==c.revision-1&&
            old.getString("id")==c.id&&old.getString("status") in setOf("approved","imported")&&
            old.getString("projectId")==c.binding.projectId&&old.getString("receiptDate")==c.date.toString()&&
            old.getLong("amountCents")==c.cents&&old.getString("category")==c.category&&
            old.getString("photoSha256")==c.photoSha256&&change.getString("photoSha256")==c.photoSha256&&
            result.getString("photoSha256")==c.photoSha256&&row.getString("id")==c.id&&
            row.getString("status")=="cancelled"&&row.getInt("revision")==c.revision&&row.getBoolean("confirmed")&&
            row.getString("projectId")==c.binding.projectId&&row.getString("receiptDate")==c.date.toString()&&
            cents(row.getDouble("amount"))==c.cents&&row.getString("category")==c.category&&
            row.getString("workerId")==old.getString("workerId")){
            "Tamamlanmış portal iptali eski fişle uyuşmuyor."
        }
        return operationId
    }
    suspend fun removeCancelled(ctx:Context,session:TeamConnection,expected:CancellationCandidate):String {
        val api=TeamApi(session);val c=expected.remote
        return removeCancelledUsing(ctx,expected,
            requireCurrent={check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}},
            read={api.json("/api/admin/receipts/${c.id}/reconciliation")},
            operation={api.json("/api/admin/receipts/${c.id}/corrections/${c.revision-1}")})
    }
    internal suspend fun removeCancelledUsing(ctx:Context,expected:CancellationCandidate,requireCurrent:()->Unit,
        read:suspend ()->JSONObject,operation:suspend ()->JSONObject):String=withContext(Dispatchers.IO){
        val c=expected.remote
        DataFiles.withLock{requireCurrent();checkCancelledLocal(ctx,expected)}
        check(exact(read(),c.id,"cancelled")==c){"Portal fişi değişti. Listeyi yenileyin."}
        val opId=verifyCancellation(operation(),c)
        check(exact(read(),c.id,"cancelled")==c){"Portal fişi doğrulama sırasında değişti."}
        DataFiles.withLock{
            requireCurrent();checkCancelledLocal(ctx,expected)
            // Store the exact old row and anti-reimport marker before deleting.
            // If interrupted here the untouched local row can be reviewed again.
            TeamReceiptCorrection.rememberRestoredCancellation(ctx,expected.before,c.revision,opId,c.photoSha256)
            val key=expected.before.key
            val weeks=ExpenseStore.load(ctx).toMutableMap()
            weeks[key]=weeks.getValue(key).filterNot{it.id==expected.before.row.id}
            ExpenseStore.save(ctx,weeks)
            // The original local image and portal evidence remain in place.
            key
        }
    }
    private fun editCandidate(ctx:Context,c:RecoveryCandidate,local:Local):EditCandidate {
        val row=local.row
        val date=TeamImport.date(row.receiptDate)
        require(c.revision>=2&&row.id=="team_${c.id}"&&TeamImport.weekKey(date)==local.week&&row.day==date.dayOfWeek.value-1)
        check(cents(row.amount)!=null&&row.category.isNotBlank()&&hash(ctx,row.image)==c.photoSha256){"Eski fiş veya fotoğrafı farklı."}
        val state=Store.load(ctx)
        check(state.projects.count{TeamProjectKeys.label(it)==row.project}==1){"Eski proje belirsiz."}
        val target=state.projects.singleOrNull{TeamProjectKeys.matches(it,c.binding)}?:error("Yeni proje belirsiz.")
        check(c.category in state.categories)
        check(row.project!=TeamProjectKeys.label(target)||date!=c.date||cents(row.amount)!=c.cents||row.category!=c.category){
            "Fişin mali bilgileri zaten aynı."
        }
        return EditCandidate(c,TeamReceiptCorrection.Located(date,row))
    }
    private fun checkEditLocal(ctx:Context,expected:EditCandidate):TeamReceiptCorrection.Located {
        check(TeamRestoreGate.paused(ctx)){"Bu işlem yalnız geri yükleme sonrası kullanılabilir."}
        TeamCorrectionSync.requireFinancialStable(ctx)
        TeamRestoreGate.requireIdle()
        BillitInvoiceJournal.requireClear(ctx)
        val c=expected.remote
        val locals=ExpenseStore.load(ctx).flatMap{(key,rows)->rows.filter{it.id==expected.before.row.id}.map{Local(key,it)}}
        val local=locals.singleOrNull()?:error("Eski fiş yok veya çift kayıtlı.")
        check(editCandidate(ctx,c,local)==expected){"Telefondaki eski fiş değişti."}
        val state=Store.load(ctx)
        val from=state.projects.single{TeamProjectKeys.label(it)==expected.before.row.project}
        val target=state.projects.single{TeamProjectKeys.matches(it,c.binding)}
        val targetLabel=TeamImport.projectLabel(state,target)
        protectPeriod(ctx,state,from,expected.before.date)
        protectPeriod(ctx,state,target,c.date)
        return TeamReceiptCorrection.Located(c.date,expected.before.row.copy(
            day=c.date.dayOfWeek.value-1,project=targetLabel,category=c.category,amount=c.cents/100.0,receiptDate=c.date.toString()))
    }
    private fun verifyEdit(ctx:Context,result:JSONObject,expected:EditCandidate,bindings:List<TeamProjectKeys.Binding>):String {
        val c=expected.remote;val before=expected.before
        val op=result.getJSONObject("correction")
        val opId=op.getString("id");require(opId.matches(Regex("[a-f0-9]{32}")))
        val old=op.getJSONObject("original");val change=op.getJSONObject("change");val row=result.getJSONObject("receipt")
        val from=Store.load(ctx).projects.singleOrNull{TeamProjectKeys.label(it)==before.row.project}
            ?:error("Eski proje bulunamadı.")
        val oldBinding=bindings.singleOrNull{TeamProjectKeys.matches(from,it)}
            ?:error("Eski proje portalda kesin eşleşmedi.")
        require(oldBinding.key.matches(Regex("[a-f0-9]{64}"))&&oldBinding.projectId.matches(Regex("[a-f0-9]{32}")))
        check(bindings.count{it.key==oldBinding.key}==1&&bindings.count{it.projectId==oldBinding.projectId}==1)
        check(bindings.singleOrNull{it.projectId==c.binding.projectId}?.copy(active=c.binding.active)==c.binding){
            "Yeni proje bağlantısı değişti."
        }
        check(op.getString("state")=="completed"&&change.getString("action")=="edit"&&
            old.getString("id")==c.id&&old.getInt("revision")==c.revision-1&&change.getInt("revision")==c.revision-1&&
            old.getString("status") in setOf("approved","imported")&&old.getString("projectId")==oldBinding.projectId&&
            old.getString("receiptDate")==before.date.toString()&&old.getLong("amountCents")==cents(before.row.amount)&&
            old.getString("category")==before.row.category&&old.getString("photoSha256")==c.photoSha256&&
            change.getString("photoSha256")==c.photoSha256&&result.getString("photoSha256")==c.photoSha256&&
            change.getString("projectId")==c.binding.projectId&&change.getString("receiptDate")==c.date.toString()&&
            cents(change.getDouble("amount"))==c.cents&&change.getString("category")==c.category&&
            row.getString("id")==c.id&&row.getString("status")=="imported"&&row.getBoolean("confirmed")&&
            row.getInt("revision")==c.revision&&row.getString("workerId")==old.getString("workerId")&&
            row.getString("projectId")==c.binding.projectId&&row.getString("receiptDate")==c.date.toString()&&
            cents(row.getDouble("amount"))==c.cents&&row.getString("category")==c.category){
            "Telefon fişi tamamlanmış düzeltmenin önceki haliyle uyuşmuyor."
        }
        return opId
    }
    suspend fun applyCompletedEdit(ctx:Context,session:TeamConnection,expected:EditCandidate):String {
        val api=TeamApi(session);val c=expected.remote
        return applyCompletedEditUsing(ctx,expected,
            requireCurrent={check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}},
            read={api.json("/api/admin/receipts/${c.id}/reconciliation")},
            operation={api.json("/api/admin/receipts/${c.id}/corrections/${c.revision-1}")},
            links={TeamProjectKeys.parse(api.json("/api/admin/apk-project-links").getJSONArray("links"))})
    }
    internal suspend fun applyCompletedEditUsing(ctx:Context,expected:EditCandidate,requireCurrent:()->Unit,
        read:suspend ()->JSONObject,operation:suspend ()->JSONObject,links:suspend ()->List<TeamProjectKeys.Binding>):String=withContext(Dispatchers.IO){
        val c=expected.remote
        DataFiles.withLock{requireCurrent();checkEditLocal(ctx,expected)}
        check(exact(read(),c.id)==c){"Portal fişi değişti. Listeyi yenileyin."}
        val op=operation()
        val bindings=links()
        check(exact(read(),c.id)==c){"Portal fişi doğrulama sırasında değişti."}
        DataFiles.withLock {
            requireCurrent()
            val after=checkEditLocal(ctx,expected)
            val opId=verifyEdit(ctx,op,expected,bindings)
            // Preserve the full authorized transition before the one atomic ledger write.
            TeamReceiptCorrection.rememberRestoredEdit(ctx,expected.before,after,c.revision,opId,c.photoSha256)
            val weeks=ExpenseStore.load(ctx).toMutableMap()
            val oldKey=expected.before.key
            weeks[oldKey]=weeks.getValue(oldKey).filterNot{it.id==expected.before.row.id}
            weeks[after.key]=(weeks[after.key].orEmpty()+after.row).sortedBy{it.day}
            ExpenseStore.save(ctx,weeks)
            after.key
        }
    }
    internal fun compare(ctx:Context,payload:JSONObject):Report=DataFiles.withLock{
        check(payload.getInt("version")==1&&payload.getBoolean("complete")){"Tam fiş listesi alınamadı."}
        val array=payload.getJSONArray("receipts")
        require(array.length()<=5000)
        val remote=(0 until array.length()).map{array.getJSONObject(it)}
        val ids=remote.map{it.getString("id")}
        require(ids.all{it.matches(Regex("[a-f0-9]{32}"))}&&ids.toSet().size==ids.size){"Portal fiş kimlikleri geçersiz veya çift."}
        val statuses=setOf("draft","submitted","approved","imported","cancelled")
        remote.forEach{row->
            require(row.getString("status") in statuses&&row.getInt("revision")>=1)
            require(row.has("receiptDate")&&row.has("projectId")&&row.has("projectLabel")&&row.has("amountCents")&&
                row.has("binding")&&row.has("photoSha256"))
            row.getBoolean("confirmed");row.getBoolean("originalAvailable");row.getBoolean("correctionPending")
            row.getString("category")
            row.nullString("photoSha256")?.let{require(it.matches(Regex("[a-f0-9]{64}")))}
        }
        val projects=Store.load(ctx).projects
        val local=ExpenseStore.load(ctx).flatMap{(week,rows)->rows.map{Local(week,it)}}
        val canonical=local.filter{TeamReceiptCorrection.isPortalSource(it.row.id)}.groupBy{it.row.id.removePrefix("team_")}
        val legacy=local.filter{it.row.id.startsWith("team_")&&!TeamReceiptCorrection.isPortalSource(it.row.id)}
        val findings=mutableListOf<Finding>()
        for(r in remote){
            val id=r.getString("id")
            val candidates=canonical[id].orEmpty()
            val l=candidates.singleOrNull()
            val status=r.getString("status")
            val remoteSummary=remoteText(r)
            fun add(kind:Kind,detail:String,recovery:RecoveryCandidate?=null,cancellation:CancellationCandidate?=null,edit:EditCandidate?=null){
                findings.add(Finding(id,kind,l?.let(::localText),remoteSummary,detail,recovery,cancellation,edit))
            }
            when {
                candidates.size>1 -> add(Kind.DUPLICATE,"${candidates.size} yerel satır aynı kaynak kimliğine sahip.")
                r.getBoolean("correctionPending") -> add(Kind.PENDING,"İşlem tamamlanmadan karşılaştırma sonucu kesin kabul edilemez.")
                status=="cancelled" -> {
                    if(l!=null){
                        val cancellation=runCatching{exactCancelledLocal(ctx,candidate(r,"cancelled"),l)}.getOrNull()
                        add(Kind.CANCELLED_LOCAL,if(cancellation==null)
                            "Portal iptali var ancak eski yerel fiş birebir doğrulanamadı. Otomatik kaldırılmadı."
                            else "Tamamlanmış iptal doğrulandıktan sonra yalnız eski yerel satır yönetici onayıyla kaldırılabilir.",
                            cancellation=cancellation)
                    }
                    else add(Kind.CANCELLED,"Aktif gider beklenmiyor.")
                }
                l==null&&status=="imported" -> {
                    val recovery=runCatching{candidate(r)}.getOrNull()
                    add(Kind.MISSING_LOCAL,if(recovery==null)"Portal daha önce aktarılmış gösteriyor; kesin kurtarma bilgisi eksik."
                        else "Portal daha önce aktarılmış gösteriyor; yönetici tek fişi doğrulayarak kurtarabilir.",recovery)
                }
                l==null -> add(Kind.WAITING,"Henüz telefon gideri beklenmeyebilir.")
                status !in setOf("approved","imported")||!r.getBoolean("confirmed") ->
                    add(Kind.DIFFERENT,"Portal fişinin onayı veya aktarım durumu uyuşmuyor.")
                else -> {
                    val problems=mutableListOf<String>()
                    val row=l.row
                    val date=runCatching{TeamImport.date(row.receiptDate)}.getOrNull()
                    if(date==null||r.nullString("receiptDate")!=row.receiptDate||
                        TeamImport.weekKey(date)!=l.week||date.dayOfWeek.value-1!=row.day)problems.add("Tarih / hafta / gün")
                    val localCents=cents(row.amount)
                    val remoteCents=if(r.isNull("amountCents"))null else r.getLong("amountCents")
                    if(localCents==null||remoteCents==null||localCents!=remoteCents)problems.add("Tutar")
                    if(row.category!=r.getString("category"))problems.add("Kategori")
                    val project=projects.singleOrNull{TeamProjectKeys.label(it)==row.project}
                    val binding=r.optJSONObject("binding")?.let{TeamProjectKeys.parse(org.json.JSONArray().put(it)).single()}
                    if(project==null||binding==null||binding.projectId!=r.nullString("projectId")||
                        !binding.key.matches(Regex("[a-f0-9]{64}"))||!TeamProjectKeys.matches(project,binding))problems.add("Proje bağlantısı")
                    val expectedHash=r.nullString("photoSha256")
                    if(expectedHash==null||!r.getBoolean("originalAvailable")||hash(ctx,row.image)!=expectedHash)
                        problems.add("Fotoğraf / orijinal")
                    if(problems.isEmpty())add(Kind.MATCH,"Kaynak, proje, tutar, tarih, kategori ve fotoğraf özeti aynı.")
                    else {
                        val edit=if(status=="imported"&&r.optBoolean("latestCompletedEdit"))
                            runCatching{editCandidate(ctx,candidate(r),l)}.getOrNull() else null
                        add(Kind.DIFFERENT,problems.joinToString(", "),edit=edit)
                    }
                }
            }
        }
        val known=ids.toSet()
        for((id,locals) in canonical.filterKeys{it !in known}){
            findings.add(Finding(id,if(locals.size>1)Kind.DUPLICATE else Kind.MISSING_REMOTE,
                locals.joinToString(" / ",transform=::localText),null,"Tam portal listesinde bu kaynak yok; kayıt silinmedi."))
        }
        for(l in legacy)findings.add(Finding(l.row.id,Kind.LEGACY,localText(l),null,"Eski kaynak biçimi; otomatik eşleştirme yapılmadı."))
        Report(findings.sortedWith(compareBy<Finding>({!it.kind.issue},{it.kind.ordinal},{it.id})),
            local.count{!it.row.id.startsWith("team_")},TeamReceiptCorrection.pending(ctx))
    }
}
