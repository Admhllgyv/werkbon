package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

/** One durable operation at a time; the ledger changes in one atomic file write.
 * Never remove an arbitrary row, or infer success from a missing row without a journal. */
internal object TeamCorrectionSync {
    const val FILE="werkbon_work_correction.json"
    private val mutex=Mutex()
    private val mutableChanges=MutableStateFlow(0L)
    val changes:StateFlow<Long> = mutableChanges
    private fun write(ctx:Context,raw:JSONObject){
        DataFiles.writeText(ctx,FILE,raw.toString())
        mutableChanges.value=mutableChanges.value+1
    }
    private var invoiceInFlight=false
    private var transferInFlight=false
    private var correctionInFlight=false
    fun tryBeginTransfer(ctx:Context):Boolean=DataFiles.withLock {
        if(invoiceInFlight||transferInFlight||correctionInFlight||pending(ctx)||TeamReceiptCorrection.pending(ctx)||TeamRestoreGate.paused(ctx))return@withLock false
        transferInFlight=true
        true
    }
    fun endTransfer()=DataFiles.withLock{transferInFlight=false}
    fun requireWorkWriteAllowed(ctx:Context)=DataFiles.withLock {
        requireClear(ctx)
        check(!invoiceInFlight&&!correctionInFlight) { "Fatura veya saat düzeltmesi devam ediyor." }
    }
    fun requireFinancialStable(ctx:Context)=DataFiles.withLock {
        requireClear(ctx)
        check(!invoiceInFlight&&!transferInFlight&&!correctionInFlight) { "Saat aktarımı, düzeltme veya fatura işlemi devam ediyor. İşlem tamamlandığında tekrar deneyin." }
    }
    fun requireLocalDraftStable(ctx:Context)=DataFiles.withLock {
        check(!pending(ctx)&&!TeamReceiptCorrection.hasUnappliedChange(ctx)) {
            "Telefondaki yarım kalan düzeltmeyi tamamlayın."
        }
        requireNoInvoice()
    }
    private fun requireIdleLedger() {
        check(!invoiceInFlight&&!transferInFlight&&!correctionInFlight) {
            "Saat aktarımı, düzeltme veya fatura işlemi devam ediyor. İşlem tamamlandığında tekrar deneyin."
        }
    }
    fun requireManualWorkAllowed(ctx:Context,replacement:Located?)=DataFiles.withLock {
        // Imports recheck overlaps under DataFiles' lock before inserting. Waiting
        // for the portal's response must not block an independent local write.
        check(!invoiceInFlight&&!correctionInFlight) {
            "Düzeltme veya fatura işlemi devam ediyor. İşlem tamamlandığında tekrar deneyin."
        }
        val staged=journal(read(ctx))
        // A locally applied but unsent correction may still be rolled back.
        // Reserve its original interval as well as the new one until verified.
        val reserved=if(staged==null)emptyList() else listOfNotNull(staged.after,staged.before.takeIf{staged.localFirst})
        if(replacement!=null)for(loc in reserved){
            val a=loc.row;val b=replacement.row
            check(loc.date!=replacement.date||a.worker!=b.worker||a.start>=b.end||b.start>=a.end) {
                "Bu saatler yarım kalan bir düzeltmeyle çakışıyor. Werkbon’da düzeltmeyi tamamlayın."
            }
        }
    }
    fun requireWerkbonReadable(ctx:Context,key:String,project:String)=DataFiles.withLock {
        requireIdleLedger()
        check(!TeamReceiptCorrection.affects(ctx,key,project)) { "Bu Werkbon için yarım kalan fiş düzeltmesini tamamlayın." }
        val staged=journal(read(ctx))
        check(staged==null||listOfNotNull(staged.before,staged.after).none{it.key==key&&it.row.project==project}) {
            "Bu Werkbon için yarım kalan düzeltmeyi tamamlayın."
        }
    }
    fun checkLedgerInvoice(ctx:Context,state:AppState,project:String,date:LocalDate) {
        val pendingInvoice=BillitInvoiceJournal.read(ctx)?.invoice
        val protected=if(pendingInvoice==null)state else state.copy(sentInvoices=state.sentInvoices+pendingInvoice)
        TeamImport.checkInvoice(protected,project,date)
    }
    private fun beginCorrection()=DataFiles.withLock {
        check(!invoiceInFlight&&!transferInFlight&&!correctionInFlight) { "Fatura veya otomatik saat aktarımı devam ediyor." }
        correctionInFlight=true
    }
    private fun endCorrection()=DataFiles.withLock{correctionInFlight=false}
    internal fun beginReceiptCorrection(ctx:Context)=DataFiles.withLock {
        check(!pending(ctx)) { "Önce yarım kalan saat düzeltmesini tamamlayın." }
        beginCorrection()
    }
    internal fun endReceiptCorrection()=endCorrection()
    data class Located(val date:LocalDate,val row:WorkEntry) {
        val key get()=TeamImport.weekKey(date)
    }
    private fun read(ctx:Context):JSONObject=JSONObject(DataFiles.readText(ctx,FILE)?:"{}")
    fun pending(ctx:Context):Boolean=DataFiles.withLock { read(ctx).length()>0 }
    fun requireClear(ctx:Context) {
        check(!pending(ctx)) { "Werkbon’daki bekleyen saat düzeltmesini tamamlayın. Fatura ve eşitleme korunuyor." }
        check(!TeamReceiptCorrection.pending(ctx)) { "Werkbon’daki yarım kalan fiş düzeltmesini tamamlayın." }
    }
    fun beginInvoice(ctx:Context,expectedWorkRevision:Long?=null) = DataFiles.withLock {
        requireFinancialStable(ctx)
        BillitInvoiceJournal.requireClear(ctx)
        check(expectedWorkRevision==null||WeekStore.changes.value==expectedWorkRevision) { "Saatler güncellendi. Fatura tutarını yeniden kontrol edin." }
        invoiceInFlight=true
    }
    fun beginInvoiceRecovery(ctx:Context)=DataFiles.withLock{
        requireFinancialStable(ctx)
        check(BillitInvoiceJournal.read(ctx)!=null){"Yarım kalan Billit işlemi yok."}
        invoiceInFlight=true
    }
    fun requireInvoiceRestoreSafe(ctx:Context)=DataFiles.withLock{
        check(!invoiceInFlight&&!transferInFlight&&!correctionInFlight){"Fatura, saat aktarımı veya düzeltme devam ediyor; yedek geri yükleme yapılamaz."}
        check(!TeamReceiptCorrection.pending(ctx)) { "Yarım kalan fiş düzeltmesini tamamlamadan yedek geri yüklenemez." }
        TeamRestoreGate.requireIdle()
        BillitInvoiceJournal.requireClear(ctx)
    }
    fun endInvoice()=DataFiles.withLock { invoiceInFlight=false }
    internal fun requireOwnerLedgerWrite()=DataFiles.withLock{requireNoInvoice()}
    /** Archive the old remote protocol request and retain the actual phone result.
     * An unapplied old request is not silently applied on upgrade. */
    internal fun adoptLegacyForAuthority(ctx:Context):Boolean=DataFiles.withLock{
        val raw=read(ctx)
        val j=journal(raw)?:return@withLock false
        check(!invoiceInFlight&&!correctionInFlight){"Yerel işlem devam ediyor."}
        val actual=currentRows(WeekStore.load(ctx),j.before.row.sourceId)
        check(actual.size<=1){"Aynı kaynak birden fazla yerel kayıtta var; mevcut saatler korunuyor."}
        TeamLocalWorkAuthority.remember(ctx,j.before,j.url,raw)
        write(ctx,JSONObject())
        true
    }
    private fun requireNoInvoice() { check(!invoiceInFlight) { "Fatura işlemi devam ediyor; saat değiştirilemez." } }
    private fun encode(loc:Located):JSONObject=JSONObject().put("date",loc.date.toString())
        .put("project",loc.row.project).put("worker",loc.row.worker).put("start",loc.row.start)
        .put("end",loc.row.end).put("pause",loc.row.pause).put("source",loc.row.sourceId)
    private fun decode(raw:JSONObject):Located {
        val date=TeamImport.date(raw.getString("date"))
        val source=raw.getString("source")
        require(source.startsWith("team:"));TeamApi.id(source.removePrefix("team:"))
        val start=raw.getInt("start");val end=raw.getInt("end");val pause=raw.getInt("pause")
        require(start in 0..1439&&end in 0..1439&&pause in 0..720&&end-start>pause)
        val project=raw.getString("project");val worker=raw.getString("worker")
        require(project.isNotBlank()&&worker.isNotBlank())
        return Located(date,WorkEntry(date.dayOfWeek.value-1,project,worker,start,pause,end,source))
    }
    private data class Journal(val url:String,val op:JSONObject?,val before:Located,val after:Located?,val revision:Int=0,
        val localFirst:Boolean=false,val deferredReason:String="",val discarding:Boolean=false)
    private fun journal(raw:JSONObject):Journal? {
        if(raw.length()==0)return null
        require(raw.getInt("version")==1)
        val url=TeamApi.normalizeUrl(raw.getString("url"))
        val before=decode(raw.getJSONObject("before"))
        require(raw.has("after"))
        val after=if(raw.isNull("after"))null else decode(raw.getJSONObject("after"))
        val op=if(raw.has("operation"))raw.getJSONObject("operation") else null
        fun flag(key:String):Boolean{
            if(!raw.has(key))return false
            require(raw.get(key) is Boolean)
            return raw.getBoolean(key)
        }
        val localFirst=flag("localFirst")
        val discarding=flag("discarding")
        val reason=if(raw.has("deferredReason"))raw.getString("deferredReason") else ""
        require(if(localFirst)reason in setOf("missing-route","offline","worker-link","project-link") else reason.isEmpty())
        if(op==null){
            require(flag("queued"))
            require(after==null||after.date==before.date&&after.row.sourceId==before.row.sourceId&&after.row.worker==before.row.worker)
            val revision=raw.optInt("revision")
            require(revision>=0&&(!discarding||revision==0&&localFirst))
            return Journal(url,null,before,after,revision,localFirst,reason,discarding)
        }
        require(!discarding)
        val original=op.getJSONObject("original");val change=op.getJSONObject("change")
        TeamApi.id(op.getString("id"))
        require(op.getString("state")=="prepared"&&original.getInt("revision")>=1&&change.getInt("revision")==original.getInt("revision"))
        require(before.row.sourceId=="team:"+TeamApi.id(original.getString("id")))
        fun matches(loc:Located,r:JSONObject)=loc.date.toString()==r.getString("workDate")&&
            loc.row.start==TeamImport.minutes(r.getString("start"))&&loc.row.end==TeamImport.minutes(r.getString("end"))&&loc.row.pause==r.getInt("breakMinutes")
        require(matches(before,original))
        when(change.getString("action")){
            "edit"->require(after!=null&&after.row.sourceId==before.row.sourceId&&after.row.worker==before.row.worker&&matches(after,change))
            "reject","cancel"->require(after==null&&change.getString("reason").isNotBlank())
            else->error("Düzeltme işlemi geçersiz.")
        }
        return Journal(url,op,before,after,localFirst=localFirst,deferredReason=reason)
    }
    fun validate(ctx:Context){journal(read(ctx))}
    private fun applied(ctx:Context,j:Journal):Boolean {
        val actual=currentRows(WeekStore.load(ctx),j.before.row.sourceId)
        return if(j.after==null)actual.isEmpty() else actual==listOf(j.after.key to j.after.row)
    }
    fun pendingLocalSaved(ctx:Context):Boolean=DataFiles.withLock{
        journal(read(ctx))?.let{!it.discarding&&(it.localFirst||it.op!=null)&&applied(ctx,it)}==true
    }
    fun pendingMessage(ctx:Context):String=DataFiles.withLock {
        val j=journal(read(ctx))?:return@withLock ""
        when{
            j.discarding->"Bekleyen değişiklik geri alınıyor. Eski saatler korunuyor."
            (j.localFirst||j.op!=null)&&applied(ctx,j)->{
                val detail=when(j.deferredReason){
                    "missing-route"->"Portalın saat düzeltme adresi bulunamadı. APK ile uyumlu portal sürümünü kontrol edin."
                    "worker-link"->"Portal çalışan bağlantısı eksik. Yalnız bu kişinin doğrulanmış hesabını kontrol edin."
                    "project-link"->"Portal proje bağlantısı eksik. İlgili proje bağlantısını kontrol edin."
                    else->"Portal eşitlemesi bekliyor."
                }
                "Değişiklik telefona kaydedildi. $detail Eşitleme tamamlanana kadar ilgili belge ve fatura işlemleri korunur."
            }
            else->"Portal düzeltmesi bekliyor. Mevcut saatler henüz değiştirilmedi. Bağlantıyı kontrol edin."
        }
    }
    private fun currentRows(weeks:Map<String,List<WorkEntry>>,source:String)=weeks.flatMap{(key,rows)->rows.filter{it.sourceId==source}.map{key to it}}
    private fun validateLocal(ctx:Context,before:Located,after:Located?,allowApplied:Boolean) {
        requireNoInvoice()
        val state=Store.load(ctx)
        checkLedgerInvoice(ctx,state,before.row.project,before.date)
        if(after!=null)checkLedgerInvoice(ctx,state,after.row.project,after.date)
        require(state.workers.count{it.name==before.row.worker}==1)
        require(listOfNotNull(before,after).all{loc->state.projects.count{TeamProjectKeys.label(it)==loc.row.project}==1})
        val weeks=WeekStore.load(ctx)
        val found=currentRows(weeks,before.row.sourceId)
        val old=found==listOf(before.key to before.row)
        val applied=if(after==null)found.isEmpty() else found==listOf(after.key to after.row)
        check(old||(allowApplied&&applied)) { "Telefondaki kaynak saatler farklı veya eksik. Eski kayıt üzerine yazılmadı." }
        if(after!=null)check(weeks[after.key].orEmpty().none{
            it.sourceId!=before.row.sourceId&&it.day==after.row.day&&it.worker==after.row.worker&&it.start<after.row.end&&after.row.start<it.end
        }) { "Yeni saatler mevcut çalışmayla çakışıyor." }
    }
    internal fun applyLocal(ctx:Context,before:Located,after:Located?)=DataFiles.withLock {
        validateLocal(ctx,before,after,true)
        val weeks=WeekStore.load(ctx).toMutableMap()
        val current=currentRows(weeks,before.row.sourceId)
        if(after==null&&current.isEmpty()||after!=null&&current==listOf(after.key to after.row))return@withLock
        check(current==listOf(before.key to before.row))
        weeks[before.key]=weeks[before.key].orEmpty().filterNot{it.sourceId==before.row.sourceId}
        if(after!=null)weeks[after.key]=weeks[after.key].orEmpty()+after.row
        WeekStore.save(ctx,weeks)
    }
    private data class CorrectionBindings(val projects:List<TeamProjectKeys.Binding>,val users:List<JSONObject>)
    private class MissingLink(val reason:String,message:String):IllegalStateException(message)
    /**
     * Manager correction is not approval-free import. Use the actual explicit
     * server account binding, not a username or another employee's draft.
     * Missing local preferences can be resolved by that exact server binding.
     * Never infer or change a conflicting identity.
     */
    private fun correctionWorker(ctx:Context,session:TeamConnection,state:AppState,id:String,users:List<JSONObject>):Worker {
        TeamApi.id(id)
        val matching=users.filter{it.getString("id")==id}
        check(matching.size<=1){"Portal çalışan kimliği tekrarlı."}
        val account=matching.singleOrNull()
            ?:throw MissingLink("worker-link","Kaynağın portal hesabı doğrulanamadı.")
        val name=account.optString("apkSourceWorker")
        if(name.isBlank())throw MissingLink("worker-link","Kaynağın doğrulanmış çalışan bağlantısı eksik.")
        val worker=state.workers.singleOrNull{it.name==name}
            ?:throw MissingLink("worker-link","Portal çalışan bağlantısı telefonda bulunamadı.")
        val names=state.workers.map{it.name}
        val confirmed=TeamWorkerLinks.confirmed(ctx,session.url,names)
        val selected=TeamWorkerLinks.selection(ctx,session.url,names)
        check(WorkerAccountResolution.bound(name,confirmed[name].orEmpty(),selected[name].orEmpty(),users)?.getString("id")==id&&
            confirmed.none{(other,value)->other!=name&&value==id}&&selected.none{(other,value)->other!=name&&value==id}){
            "Bu kaydın çalışan hesabı başka bir bağlantıyla çelişiyor. Portal değiştirilmedi."
        }
        return worker
    }
    private fun locations(ctx:Context,session:TeamConnection,original:JSONObject,change:JSONObject,bindings:CorrectionBindings):Pair<Located,Located?> {
        val state=Store.load(ctx)
        val source="team:"+TeamApi.id(original.getString("id"))
        val worker=correctionWorker(ctx,session,state,original.getString("workerId"),bindings.users)
        fun loc(raw:JSONObject):Located{
            val row=JSONObject(original.toString())
            for(k in listOf("projectId","workDate","start","end","breakMinutes"))row.put(k,raw.get(k))
            val matches=bindings.projects.filter{it.projectId==row.getString("projectId")}
            check(matches.size<=1){"Portal proje kimliği tekrarlı."}
            val remote=matches.singleOrNull()
                ?:throw MissingLink("project-link","Kaynağın doğrulanmış proje bağlantısı eksik.")
            check(remote.key.matches(Regex("[a-f0-9]{64}"))&&bindings.projects.count{it.key==remote.key}==1){"Portal proje bağlantısı geçersiz veya tekrarlı."}
            val project=state.projects.singleOrNull{TeamProjectKeys.matches(it,remote)}
                ?:throw MissingLink("project-link","Portal projesi telefonda kesin eşleşmedi.")
            val date=TeamImport.date(row.getString("workDate"))
            val entry=WorkEntry(date.dayOfWeek.value-1,TeamImport.projectLabel(state,project),worker.name,
                TeamImport.minutes(row.getString("start")),row.getInt("breakMinutes"),TeamImport.minutes(row.getString("end")),source)
            require(entry.end-entry.start>entry.pause&&entry.pause in 0..720)
            return Located(date,entry)
        }
        return loc(original) to if(change.getString("action")=="edit")loc(change) else null
    }
    private fun same(a:JSONObject,b:JSONObject):Boolean {
        fun keys(x:JSONObject)=x.keys().asSequence().toSet()
        return keys(a)==keys(b)&&keys(a).all{key->
            val x=a.get(key);val y=b.get(key)
            if(x is JSONObject&&y is JSONObject)same(x,y) else x==y
        }
    }
    /** The production protocol and its regression tests share the same state
     * machine. Only the authenticated HTTP boundary is replaceable in tests. */
    internal interface Transport {
        val session:TeamConnection
        fun requireCurrent()
        suspend fun json(path:String,method:String="GET",body:JSONObject?=null):JSONObject
    }
    private fun live(ctx:Context,connection:TeamConnection):Transport=object:Transport{
        override val session=connection
        private val api=TeamApi(session)
        override fun requireCurrent(){check(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti."}}
        override suspend fun json(path:String,method:String,body:JSONObject?):JSONObject{
            requireCurrent()
            return api.json(path,method,body).also{requireCurrent()}
        }
    }
    private suspend fun bindings(transport:Transport):CorrectionBindings {
        val projects=TeamProjectKeys.parse(transport.json("/api/admin/apk-project-links").getJSONArray("links"))
        val users=transport.json("/api/admin/users").getJSONArray("users")
        return CorrectionBindings(projects,(0 until users.length()).map{users.getJSONObject(it)})
    }

    private class ReadUnavailable(val reason:String,val original:Exception):Exception(original)
    // Only read-only preflight failures can qualify for deferred local save.
    // 404 for an individual missing record, auth/conflict errors and ambiguous
    // POST outcomes must never be treated as an old portal or safe offline write.
    private suspend fun <T> queuedRead(block:suspend ()->T):T {
        try{return block()}
        catch(e:CancellationException){throw e}
        catch(e:TeamApi.HttpFailure){
            if(e.status==404&&e.detail=="Sayfa bulunamadı.")throw ReadUnavailable("missing-route",e)
            throw e
        }
        catch(e:IOException){throw ReadUnavailable("offline",e)}
    }
    private suspend fun finishOrDefer(ctx:Context,transport:Transport):Boolean{
        val j=DataFiles.withLock{journal(read(ctx))}?:return false
        check(j.url==transport.session.url){"Yarım kalan düzeltme başka bir ekip bağlantısına ait."}
        if(j.discarding){
            DataFiles.withLock{finishDiscard(ctx,j)}
            return false
        }
        if(j.localFirst&&j.op==null){
            check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
            transport.requireCurrent()
            applyLocal(ctx,j.before,j.after)
        }
        return try{finish(ctx,transport)}
        catch(e:ReadUnavailable){
            DataFiles.withLock{
                val raw=read(ctx);val saved=journal(raw)?:throw e.original
                if(saved.op!=null||saved.revision!=0||saved.discarding||
                    saved.url!=transport.session.url||TeamRestoreGate.paused(ctx))throw e.original
                transport.requireCurrent()
                validateLocal(ctx,saved.before,saved.after,saved.localFirst)
                if(!saved.localFirst||saved.deferredReason!=e.reason){
                    // Write the complete original and intended row BEFORE changing
                    // the local ledger. Backups preserve the exact pending intent.
                    raw.put("localFirst",true).put("deferredReason",e.reason)
                    journal(raw);write(ctx,raw)
                }
                applyLocal(ctx,saved.before,saved.after)
                false // local save, not a successful portal completion
            }
        }
    }

    private suspend fun finish(ctx:Context,transport:Transport):Boolean {
        val session=transport.session
        val j=DataFiles.withLock{journal(read(ctx))}?:return false
        check(j.url==session.url) { "Yarım kalan düzeltme başka bir ekip bağlantısına ait." }
        val operation=j.op ?: return prepareQueued(ctx,transport,j)
        val id=TeamApi.id(operation.getString("id"))
        val current=transport.json("/api/admin/work-corrections/$id").getJSONObject("correction")
        check(current.getString("id")==id&&same(current.getJSONObject("original"),operation.getJSONObject("original"))&&same(current.getJSONObject("change"),operation.getJSONObject("change"))) { "Sunucu düzeltmesi değişti." }
        val original=operation.getJSONObject("original");val change=operation.getJSONObject("change")
        val bindings=bindings(transport)
        DataFiles.withLock {
            transport.requireCurrent()
            check(locations(ctx,session,original,change,bindings)==(j.before to j.after)) { "Çalışan veya proje bağlantısı değişti." }
            if(current.getString("state")=="prepared")applyLocal(ctx,j.before,j.after)
            else {
                check(current.getString("state")=="completed")
                check(applied(ctx,j)) { "Sunucu tamamlandı ancak telefon kaydı farklı; otomatik tekrar uygulanmadı." }
            }
        }
        if(current.getString("state")=="prepared"){
            val result=transport.json("/api/admin/work-corrections/$id/complete","POST",JSONObject().put("revision",original.getInt("revision"))).getJSONObject("correction")
            check(result.getString("id")==id&&result.getString("state")=="completed"&&
                same(result.getJSONObject("original"),original)&&same(result.getJSONObject("change"),change))
        }
        DataFiles.withLock{
            transport.requireCurrent()
            check(applied(ctx,j)){"Telefondaki sonuç değişti."}
            write(ctx,JSONObject())
        }
        return true
    }
    suspend fun resume(ctx:Context,session:TeamConnection):Boolean=resumeUsing(ctx,live(ctx,session))
    internal suspend fun resumeUsing(ctx:Context,transport:Transport):Boolean=mutex.withLock{
        withContext(Dispatchers.IO){
            if(!pending(ctx))return@withContext false
            beginCorrection()
            try { finishOrDefer(ctx,transport) } finally { endCorrection() }
        }
    }
    fun canDiscardQueued(ctx:Context):Boolean=DataFiles.withLock {
        journal(read(ctx))?.let { it.op==null&&it.revision==0 }==true
    }

    private fun finishDiscard(ctx:Context,j:Journal)=DataFiles.withLock{
        check(j.op==null&&j.revision==0&&j.discarding)
        validateLocal(ctx,j.before,j.after,true)
        val weeks=WeekStore.load(ctx).toMutableMap()
        val actual=currentRows(weeks,j.before.row.sourceId)
        if(actual!=listOf(j.before.key to j.before.row)){
            check(applied(ctx,j)){"Telefondaki kayıt değişti; geri alınmadı."}
            val old=j.before.row
            check(weeks[j.before.key].orEmpty().none{
                it.sourceId!=old.sourceId&&it.day==old.day&&it.worker==old.worker&&it.start<old.end&&old.start<it.end
            }){"Eski saatler başka bir çalışmayla çakışıyor. Geri alınmadı."}
            if(j.after!=null)weeks[j.after.key]=weeks[j.after.key].orEmpty().filterNot{it.sourceId==old.sourceId}
            weeks[j.before.key]=weeks[j.before.key].orEmpty()+old
            WeekStore.save(ctx,weeks)
        }
        write(ctx,JSONObject())
    }
    fun discardQueued(ctx:Context)=DataFiles.withLock {
        requireIdleLedger()
        val raw=read(ctx);val j=journal(raw)?:error("Bekleyen düzeltme yok.")
        check(j.op==null&&j.revision==0) { "Gönderilmiş düzeltme önce portalda doğrulanmalı." }
        if(j.localFirst){
            // A crash between restoring the original and clearing the journal
            // must resume the rollback, not submit the discarded edit.
            validateLocal(ctx,j.before,j.after,true)
            raw.put("discarding",true)
            write(ctx,raw)
            finishDiscard(ctx,requireNotNull(journal(raw)))
        }else write(ctx,JSONObject())
    }

    suspend fun changeFromWerkbon(ctx:Context,before:Located,replacement:WorkEntry?){
        withContext(Dispatchers.IO){
            DataFiles.withLock{
                adoptLegacyForAuthority(ctx)
                TeamLocalWorkAuthority.change(ctx,before,replacement)
            }
        }
    }
    internal suspend fun changeUsing(ctx:Context,transport:Transport,before:Located,replacement:WorkEntry?):Unit=mutex.withLock{
        withContext(Dispatchers.IO){
            check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
            transport.requireCurrent()
            val after=replacement?.let{Located(before.date,it)}
            beginCorrection()
            try {
                stageFromWerkbon(ctx,transport.session.url,before,after)
                finishOrDefer(ctx,transport)
            } finally { endCorrection() }
        }
    }

    internal fun stageFromWerkbon(ctx:Context,url:String,before:Located,after:Located?)=DataFiles.withLock {
        check(!TeamReceiptCorrection.pending(ctx)) { "Önce yarım kalan fiş düzeltmesini tamamlayın." }
        val current=journal(read(ctx))
        if(current!=null) {
            check(current.url==url&&!current.discarding){"Önce mevcut düzeltmeyi tamamlayın."}
            if(current.before==before&&current.after==after)return@withLock
            // RC4 may have left an unsent old request after a missing GET route.
            // Replace only an unapplied intent for the exact same original row.
            check(current.op==null&&current.revision==0&&!current.localFirst&&current.before==before){
                "Önce Werkbon’daki bekleyen düzeltmeyi tamamlayın veya gönderilmediyse geri alın."
            }
        }
        validateLocal(ctx,before,after,false)
        val queued=JSONObject().put("version",1).put("url",url).put("queued",true)
            .put("before",encode(before)).put("after",after?.let(::encode)?:JSONObject.NULL)
        journal(queued)
        write(ctx,queued)
    }

    private suspend fun prepareQueued(ctx:Context,transport:Transport,saved:Journal):Boolean {
        val before=saved.before
        val replacement=saved.after?.row
        val id=TeamApi.id(before.row.sourceId.removePrefix("team:"))
        val row=queuedRead{transport.json("/api/admin/entries/$id/werkbon")}.getJSONObject("entry")
        check(row.getString("id")==id){"Sunucudaki kaynak kayıt uyuşmuyor."}
        // An actual changed remote source is a conflict, not a missing link.
        check(row.getString("status") in setOf("approved","imported")&&
            row.getString("workDate")==before.date.toString()&&
            TeamImport.minutes(row.getString("start"))==before.row.start&&
            TeamImport.minutes(row.getString("end"))==before.row.end&&row.getInt("breakMinutes")==before.row.pause){
            "Portalın eski çalışma saatleri farklı; kayıt değiştirilmedi."
        }
        val revision=row.getInt("revision");require(revision>=1)
        check(saved.revision==0||saved.revision==revision){"Portal kaydının sürümü değişti. Bekleyen işlem uygulanmadı."}
        val request=JSONObject().put("revision",revision)
        val currentBindings=queuedRead{bindings(transport)}
        // Validate the old row before looking for a new target project.
        try{
            DataFiles.withLock {
                transport.requireCurrent()
                check(locations(ctx,transport.session,row,JSONObject().put("action","cancel"),currentBindings).first==before){
                    "Telefondaki eski kayıt ve portalın güncel saatleri farklı; portal değiştirilmedi."
                }
            }
        }catch(e:MissingLink){throw ReadUnavailable(e.reason,e)}
        if(replacement==null) request.put("action","cancel").put("reason","Yönetici kaydı Werkbon’dan iptal etti.")
        else {
            check(replacement.worker==before.row.worker&&replacement.day==before.row.day&&replacement.sourceId==before.row.sourceId)
            val state=Store.load(ctx)
            val selected=state.projects.singleOrNull { TeamProjectKeys.label(it)==replacement.project }
                ?: error("Yerel proje eşleşmesi belirsiz.")
            val matching=currentBindings.projects.filter{TeamProjectKeys.matches(selected,it)}
            check(matching.size<=1){"Yeni proje bağlantısı tekrarlı."}
            val project=matching.singleOrNull()
                ?:throw ReadUnavailable("project-link",MissingLink("project-link","Yeni proje Ekip portalıyla eşleşmemiş."))
            request.put("action","edit").put("reason","").put("note",row.getString("note"))
                .put("workDate",before.date.toString()).put("projectId",project.projectId)
                .put("start",hm(replacement.start)).put("end",hm(replacement.end)).put("breakMinutes",replacement.pause)
        }
        prepare(ctx,transport,row,request,before,saved,currentBindings)
        return finish(ctx,transport)
    }
    suspend fun change(ctx:Context,session:TeamConnection,row:JSONObject,request:JSONObject,expected:Located?=null)=mutex.withLock{
        withContext(Dispatchers.IO){
            check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
            requireClear(ctx)
            beginCorrection()
            try {
                val transport=live(ctx,session)
                prepare(ctx,transport,row,request,expected,null,bindings(transport))
                finish(ctx,transport)
            } finally { endCorrection() }
        }
    }

    private suspend fun prepare(ctx:Context,transport:Transport,row:JSONObject,request:JSONObject,expected:Located?,queued:Journal?,
        bindings:CorrectionBindings){
        val session=transport.session
        val id=TeamApi.id(row.getString("id"))
        require(row.getString("status") in setOf("approved","imported")&&request.getInt("revision")==row.getInt("revision"))
        DataFiles.withLock{
            transport.requireCurrent()
            val (before,after)=try{locations(ctx,session,row,request,bindings)}
            catch(e:MissingLink){if(queued!=null)throw ReadUnavailable(e.reason,e) else throw e}
            check(expected==null||expected==before){"Telefondaki eski kayıt ve portalın güncel saatleri farklı; portal değiştirilmedi."}
            validateLocal(ctx,before,after,queued?.localFirst==true)
            if(queued!=null) {
                check(queued.before==before&&queued.after==after) { "Bekleyen düzeltme, güncel çalışan veya proje bağlantısıyla eşleşmiyor." }
                val record=read(ctx).put("revision",request.getInt("revision"))
                journal(record)
                write(ctx,record)
            }
        }
        val op=transport.json("/api/admin/entries/$id/prepare-correction","POST",request).getJSONObject("correction")
        val original=op.getJSONObject("original");val change=op.getJSONObject("change")
        require(op.getString("state")=="prepared"&&original.getString("id")==id&&original.getInt("revision")==row.getInt("revision"))
        for(k in listOf("workerId","projectId","workDate","start","end","breakMinutes","revision"))check(original.getString(k)==row.getString(k))
        for(k in request.keys().asSequence())check(request.getString(k)==change.getString(k))
        DataFiles.withLock{
            transport.requireCurrent()
            val (before,after)=locations(ctx,session,original,change,bindings)
            validateLocal(ctx,before,after,queued?.localFirst==true)
            val saved=JSONObject().put("version",1).put("url",session.url).put("operation",op).put("before",encode(before))
                .put("after",after?.let(::encode)?:JSONObject.NULL)
            if(queued?.localFirst==true)saved.put("localFirst",true).put("deferredReason",queued.deferredReason)
            journal(saved)
            write(ctx,saved)
        }
    }
}
