package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.Dispatchers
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
        val reserved=journal(read(ctx))?.after
        if(reserved!=null&&replacement!=null){
            val a=reserved.row;val b=replacement.row
            check(reserved.date!=replacement.date||a.worker!=b.worker||a.start>=b.end||b.start>=a.end) {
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
        check(!pending(ctx)) { "Ekip bölümündeki yarım kalan saat düzeltmesini tamamlayın." }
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
    private data class Journal(val url:String,val op:JSONObject?,val before:Located,val after:Located?,val revision:Int=0)
    private fun journal(raw:JSONObject):Journal? {
        if(raw.length()==0)return null
        require(raw.getInt("version")==1)
        val url=TeamApi.normalizeUrl(raw.getString("url"))
        val before=decode(raw.getJSONObject("before"))
        val after=raw.optJSONObject("after")?.let(::decode)
        val op=raw.optJSONObject("operation")
        if(op==null){
            require(raw.optBoolean("queued"))
            require(after==null||after.date==before.date&&after.row.sourceId==before.row.sourceId&&after.row.worker==before.row.worker)
            val revision=raw.optInt("revision")
            require(revision>=0)
            return Journal(url,null,before,after,revision)
        }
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
        return Journal(url,op,before,after)
    }
    fun validate(ctx:Context){journal(read(ctx))}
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
    private fun locations(ctx:Context,session:TeamConnection,original:JSONObject,change:JSONObject,bindings:List<TeamProjectKeys.Binding>):Pair<Located,Located?> {
        val state=Store.load(ctx)
        val source="team:"+TeamApi.id(original.getString("id"))
        fun loc(raw:JSONObject):Located{
            val row=JSONObject(original.toString())
            for(k in listOf("projectId","workDate","start","end","breakMinutes"))row.put(k,raw.get(k))
            val binding=TeamAutomaticWork.resolve(ctx,session,row,state,bindings,allowPaused=true)?:error("Kesin çalışan ve proje bağlantısı gerekli.")
            val date=TeamImport.date(row.getString("workDate"))
            val entry=WorkEntry(date.dayOfWeek.value-1,TeamImport.projectLabel(state,binding.project),binding.worker.name,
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
    private suspend fun finish(ctx:Context,session:TeamConnection):Boolean {
        val j=DataFiles.withLock{journal(read(ctx))}?:return false
        check(j.url==session.url) { "Yarım kalan düzeltme başka bir ekip bağlantısına ait." }
        val operation=j.op ?: return prepareQueued(ctx,session,j)
        val api=TeamApi(session);val id=TeamApi.id(operation.getString("id"))
        val current=api.json("/api/admin/work-corrections/$id").getJSONObject("correction")
        check(current.getString("id")==id&&same(current.getJSONObject("original"),operation.getJSONObject("original"))&&same(current.getJSONObject("change"),operation.getJSONObject("change"))) { "Sunucu düzeltmesi değişti." }
        val original=operation.getJSONObject("original");val change=operation.getJSONObject("change")
        val bindings=TeamCatalogSync.projectBindings(api)
        DataFiles.withLock {
            check(locations(ctx,session,original,change,bindings)==(j.before to j.after)) { "Çalışan veya proje bağlantısı değişti." }
            if(current.getString("state")=="prepared")applyLocal(ctx,j.before,j.after)
            else {
                check(current.getString("state")=="completed")
                val actual=currentRows(WeekStore.load(ctx),j.before.row.sourceId)
                check(if(j.after==null)actual.isEmpty() else actual==listOf(j.after.key to j.after.row)) { "Sunucu tamamlandı ancak telefon kaydı farklı; otomatik tekrar uygulanmadı." }
            }
        }
        if(current.getString("state")=="prepared"){
            val result=api.json("/api/admin/work-corrections/$id/complete","POST",JSONObject().put("revision",original.getInt("revision"))).getJSONObject("correction")
            check(result.getString("id")==id&&result.getString("state")=="completed")
        }
        DataFiles.withLock{DataFiles.writeText(ctx,FILE,"{}")}
        return true
    }
    suspend fun resume(ctx:Context,session:TeamConnection):Boolean=mutex.withLock{
        withContext(Dispatchers.IO){
            if(!pending(ctx))return@withContext false
            beginCorrection()
            try { finish(ctx,session) } finally { endCorrection() }
        }
    }
    fun canDiscardQueued(ctx:Context):Boolean=DataFiles.withLock {
        journal(read(ctx))?.let { it.op==null&&it.revision==0 }==true
    }

    fun discardQueued(ctx:Context)=DataFiles.withLock {
        requireIdleLedger()
        check(canDiscardQueued(ctx)) { "Gönderilmiş düzeltme önce portalda doğrulanmalı." }
        DataFiles.writeText(ctx,FILE,"{}")
    }

    suspend fun changeFromWerkbon(ctx:Context,before:Located,replacement:WorkEntry?):Unit=mutex.withLock{
        withContext(Dispatchers.IO){
            val session=TeamCredentials.load(ctx)?:error("Bu kayıt portalda da korunuyor. Düzeltmek için kayıtlı Ekip portalına bağlanın.")
            check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
            val after=replacement?.let{Located(before.date,it)}
            beginCorrection()
            try {
                stageFromWerkbon(ctx,session.url,before,after)
                finish(ctx,session)
            } finally { endCorrection() }
        }
    }

    internal fun stageFromWerkbon(ctx:Context,url:String,before:Located,after:Located?)=DataFiles.withLock {
        check(!TeamReceiptCorrection.pending(ctx)) { "Önce yarım kalan fiş düzeltmesini tamamlayın." }
        val current=journal(read(ctx))
        if(current!=null) {
            check(current.before==before&&current.after==after){"Önce Werkbon’daki yarım kalan düzeltmeyi tamamlayın."}
        } else {
            validateLocal(ctx,before,after,false)
            val queued=JSONObject().put("version",1).put("url",url).put("queued",true)
                .put("before",encode(before)).put("after",after?.let(::encode)?:JSONObject.NULL)
            journal(queued)
            DataFiles.writeText(ctx,FILE,queued.toString())
        }
    }

    private suspend fun prepareQueued(ctx:Context,session:TeamConnection,saved:Journal):Boolean {
        val before=saved.before
        val replacement=saved.after?.row
        val id=TeamApi.id(before.row.sourceId.removePrefix("team:"))
        val api=TeamApi(session)
        val row=api.json("/api/admin/entries/$id/werkbon").getJSONObject("entry")
        check(row.getString("id")==id){"Sunucudaki kaynak kayıt uyuşmuyor."}
        val revision=row.getInt("revision")
        check(saved.revision==0||saved.revision==revision){"Portal kaydının sürümü değişti. Bekleyen işlem uygulanmadı."}
        val request=JSONObject().put("revision",revision)
        if(replacement==null) request.put("action","cancel").put("reason","Yönetici kaydı Werkbon’dan iptal etti.")
        else {
            check(replacement.worker==before.row.worker&&replacement.day==before.row.day&&replacement.sourceId==before.row.sourceId)
            val state=Store.load(ctx)
            val selected=state.projects.singleOrNull { TeamProjectKeys.label(it)==replacement.project }
                ?: error("Yerel proje eşleşmesi belirsiz.")
            val project=TeamCatalogSync.projectBindings(api).singleOrNull { TeamProjectKeys.matches(selected,it) }
                ?: error("Bu proje Ekip portalıyla eşleşmemiş. Bağlantılar → Senkronizasyon bölümünden katalog eşitlemesini kontrol edin.")
            request.put("action","edit").put("reason","").put("note",row.getString("note"))
                .put("workDate",before.date.toString()).put("projectId",project.projectId)
                .put("start",hm(replacement.start)).put("end",hm(replacement.end)).put("breakMinutes",replacement.pause)
        }
        prepare(ctx,session,row,request,before,saved)
        return finish(ctx,session)
    }
    suspend fun change(ctx:Context,session:TeamConnection,row:JSONObject,request:JSONObject,expected:Located?=null)=mutex.withLock{
        withContext(Dispatchers.IO){
            check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
            requireClear(ctx)
            beginCorrection()
            try {
                prepare(ctx,session,row,request,expected,null)
                finish(ctx,session)
            } finally { endCorrection() }
        }
    }

    private suspend fun prepare(ctx:Context,session:TeamConnection,row:JSONObject,request:JSONObject,expected:Located?,queued:Journal?){
        val api=TeamApi(session);val id=TeamApi.id(row.getString("id"))
        require(row.getString("status") in setOf("approved","imported")&&request.getInt("revision")==row.getInt("revision"))
        val bindings=TeamCatalogSync.projectBindings(api)
        DataFiles.withLock{
            val (before,after)=locations(ctx,session,row,request,bindings)
            check(expected==null||expected==before){"Telefondaki kayıt ve portalın güncel saatleri farklı; değişiklik uygulanmadı."}
            validateLocal(ctx,before,after,false)
            if(queued!=null) {
                check(queued.before==before&&queued.after==after) { "Bekleyen düzeltme, güncel çalışan veya proje bağlantısıyla eşleşmiyor." }
                val record=read(ctx).put("revision",request.getInt("revision"))
                journal(record)
                DataFiles.writeText(ctx,FILE,record.toString())
            }
        }
        val op=api.json("/api/admin/entries/$id/prepare-correction","POST",request).getJSONObject("correction")
        val original=op.getJSONObject("original");val change=op.getJSONObject("change")
        require(op.getString("state")=="prepared"&&original.getString("id")==id&&original.getInt("revision")==row.getInt("revision"))
        for(k in listOf("workerId","projectId","workDate","start","end","breakMinutes","revision"))check(original.getString(k)==row.getString(k))
        for(k in request.keys().asSequence())check(request.getString(k)==change.getString(k))
        DataFiles.withLock{
            val (before,after)=locations(ctx,session,original,change,bindings)
            validateLocal(ctx,before,after,false)
            val saved=JSONObject().put("version",1).put("url",session.url).put("operation",op).put("before",encode(before))
                .put("after",after?.let(::encode)?:JSONObject.NULL)
            journal(saved)
            DataFiles.writeText(ctx,FILE,saved.toString())
        }
    }
}
