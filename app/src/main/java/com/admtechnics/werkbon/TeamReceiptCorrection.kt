package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate

/** An exact, durable receipt operation. The original image never changes.
 * A local write precedes the final server ACK; uncertain requests are replayed,
 * never guessed. The retained source IDs prevent delayed exports resurrecting
 * a cancelled or locally corrected receipt. No tokens enter this file. */
internal object TeamReceiptCorrection {
    const val FILE = "werkbon_receipt_correction.json"
    private val mutex = Mutex()
    /** The recovery state machine can be exercised without device credentials or a real portal.
     * Production always uses the private HTTPS adapter; no configurable test URL/token is stored. */
    internal interface Transport {
        val url:String
        fun requireCurrent()
        suspend fun json(path:String,method:String="GET",body:JSONObject?=null):JSONObject
    }
    private fun live(ctx:Context,session:TeamConnection):Transport=object:Transport {
        override val url=session.url
        private val api=TeamApi(session)
        override fun requireCurrent() {
            check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}
        }
        override suspend fun json(path:String,method:String,body:JSONObject?):JSONObject {
            requireCurrent()
            return api.json(path,method,body)
        }
    }
    private val mutableChanges = MutableStateFlow(0L)
    val changes: StateFlow<Long> = mutableChanges
    data class Located(val date: LocalDate, val row: Expense) {
        val key get() = TeamImport.weekKey(date)
    }
    private data class Journal(val url:String?,val before:Located,val after:Located?,
        val photoHash:String,val request:JSONObject?,val workerId:String?,val oldProjectId:String?,val abandoning:Boolean=false,val localFirst:Boolean=false)
    fun isPortalSource(id:String):Boolean=id.matches(Regex("team_[a-f0-9]{32}"))
    private fun source(id:String):String {
        require(isPortalSource(id)) { "Fişin portal kaynak kimliği doğrulanamadı." }
        return id.removePrefix("team_")
    }
    private fun hash(value:String) = value.matches(Regex("[a-f0-9]{64}"))
    private fun cents(value:Double):Long {
        require(value.isFinite() && value>0 && value<=1_000_000) { "Fiş tutarı pozitif olmalı." }
        return try { BigDecimal.valueOf(value).movePointRight(2).longValueExact() }
        catch(_:ArithmeticException) { throw IllegalArgumentException("Fiş tutarı en fazla iki ondalık basamaklı olmalı.") }
    }
    private fun validateLocation(loc:Located) {
        source(loc.row.id)
        require(loc.date==TeamImport.date(loc.row.receiptDate)&&loc.row.day==loc.date.dayOfWeek.value-1)
        require(loc.row.project.isNotBlank()&&loc.row.category.isNotBlank()&&loc.row.category.length<=100)
        require(loc.row.image.matches(Regex("[A-Za-z0-9_.-]+"))&&loc.row.image !in listOf(".",".."))
        cents(loc.row.amount)
    }
    private fun encode(loc:Located)=JSONObject().put("date",loc.date.toString()).put("row",expenseJson(loc.row))
    private fun decode(raw:JSONObject)=Located(TeamImport.date(raw.getString("date")),expenseFromJson(raw.getJSONObject("row"))).also(::validateLocation)
    private fun read(ctx:Context):JSONObject=JSONObject(DataFiles.readText(ctx,FILE)?:"{}")
    private fun retired(root:JSONObject):Set<String> {
        if(root.length()==0)return emptySet()
        require(root.getInt("version")==1)
        val rows=root.getJSONArray("corrected")
        val ids=(0 until rows.length()).map{rows.getString(it).also { value -> source(value) }}
        require(ids.size==ids.toSet().size)
        return ids.toSet()
    }
    /** Restore-only cancellation authorizations are written before removing a
     * row. They preserve its exact prior value and fence late imports. The
     * ledger itself decides whether the authorized removal has been applied. */
    private fun restoredCancellations(root:JSONObject):Map<String,JSONObject> {
        val ids=retired(root)
        if(!root.has("restoredCancellations"))return emptyMap()
        val rows=root.getJSONArray("restoredCancellations")
        val result=linkedMapOf<String,JSONObject>()
        for(i in 0 until rows.length()){
            val item=rows.getJSONObject(i)
            val loc=decode(item.getJSONObject("before"))
            require(loc.row.id in ids&&item.getInt("revision")>=2)
            require(item.getString("operationId").matches(Regex("[a-f0-9]{32}"))&&hash(item.getString("photoSha256")))
            require(result.put(loc.row.id,item)==null){"Geri yükleme iptal geçmişi tekrarlı."}
        }
        return result
    }
    /** Exact before/after snapshots of an explicitly reviewed restore-only edit.
     * Multiple revisions of a source may be retained, never overwritten. */
    private fun restoredEdits(root:JSONObject):Map<Pair<String,Int>,JSONObject>{
        val ids=retired(root)
        if(!root.has("restoredEdits"))return emptyMap()
        val rows=root.getJSONArray("restoredEdits")
        val result=linkedMapOf<Pair<String,Int>,JSONObject>()
        for(i in 0 until rows.length()){
            val item=rows.getJSONObject(i)
            val before=decode(item.getJSONObject("before"));val after=decode(item.getJSONObject("after"))
            val revision=item.getInt("revision")
            require(before.row.id in ids&&before.row.id==after.row.id&&before.row.image==after.row.image&&before!=after&&revision>=2)
            require(item.getString("operationId").matches(Regex("[a-f0-9]{32}"))&&hash(item.getString("photoSha256")))
            require(result.put(before.row.id to revision,item)==null){"Geri yükleme düzeltme geçmişi tekrarlı."}
        }
        return result
    }
    private fun journal(root:JSONObject):Journal? {
        restoredCancellations(root)
        restoredEdits(root)
        val raw=root.optJSONObject("pending")?:return null
        val before=decode(raw.getJSONObject("before"))
        val after=raw.optJSONObject("after")?.let(::decode)
        require(after==null||after.row.id==before.row.id&&after.row.image==before.row.image)
        val sha=raw.getString("photoHash");require(hash(sha))
        val request=raw.optJSONObject("request")
        val worker=raw.optString("workerId").takeIf{it.isNotBlank()}
        val project=raw.optString("oldProjectId").takeIf{it.isNotBlank()}
        if(request!=null) {
            require(worker!=null&&worker.matches(Regex("[a-f0-9]{32}"))&&project!=null&&project.matches(Regex("[a-f0-9]{32}")))
            require(request.getInt("revision") in 1 until Int.MAX_VALUE && request.getString("photoSha256")==sha)
            if(after==null)require(request.getString("action")=="cancel"&&request.getString("reason").isNotBlank())
            else require(request.getString("action")=="edit"&&request.getString("receiptDate")==after.date.toString()&&
                cents(request.getDouble("amount"))==cents(after.row.amount)&&request.getString("category")==after.row.category&&
                request.getString("projectId").matches(Regex("[a-f0-9]{32}")))
        }else require(worker==null&&project==null)
        val abandoning=raw.optBoolean("abandoning",false)
        require(!abandoning||request!=null)
        val localFirst=raw.optBoolean("localFirst",false)
        val url=if(raw.isNull("url"))null else TeamApi.normalizeUrl(raw.getString("url"))
        require(url!=null||localFirst&&request==null)
        return Journal(url,before,after,sha,request,worker,project,abandoning,localFirst)
    }
    fun validate(ctx:Context) { journal(read(ctx)) }
    fun pending(ctx:Context):Boolean=DataFiles.withLock{journal(read(ctx))!=null}
    fun hasUnappliedChange(ctx:Context):Boolean=DataFiles.withLock {
        journal(read(ctx))?.let{!it.localFirst||!applied(ctx,it)}==true
    }
    fun affects(ctx:Context,key:String,project:String):Boolean=DataFiles.withLock{
        val j=journal(read(ctx))?:return@withLock false
        (!j.localFirst||!applied(ctx,j))&&listOfNotNull(j.before,j.after).any{it.key==key&&it.row.project==project}
    }
    fun requireImportAllowed(ctx:Context,id:String)=DataFiles.withLock{
        val root=read(ctx)
        check(id !in retired(root)&&journal(root)?.before?.row?.id!=id) {
            "Bu fiş için yönetici düzeltmesi var. Eski aktarım uygulanmadı."
        }
        check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
    }
    /** Separate, explicit restore-only action; never bypass the ordinary import barrier. */
    internal fun requireMissingRestoreAllowed(ctx:Context,id:String)=DataFiles.withLock {
        source(id)
        check(TeamRestoreGate.paused(ctx)){"Bu kurtarma işlemi yalnız geri yükleme sonrası kullanılabilir."}
        val root=read(ctx)
        check(journal(root)==null&&id !in retired(root)){
            "Fiş düzeltme geçmişi var. Eksik satır otomatik kurtarılamaz."
        }
    }
    internal fun rememberRestoredCancellation(ctx:Context,before:Located,revision:Int,operationId:String,photoSha256:String)=DataFiles.withLock {
        check(TeamRestoreGate.paused(ctx)){"Bu işlem yalnız geri yükleme sonrası kullanılabilir."}
        validateLocation(before)
        require(revision>=2&&operationId.matches(Regex("[a-f0-9]{32}"))&&hash(photoSha256))
        val root=read(ctx)
        check(journal(root)==null){"Önce bekleyen fiş düzeltmesini tamamlayın."}
        val recorded=restoredCancellations(root)
        val entry=JSONObject().put("before",encode(before)).put("revision",revision)
            .put("operationId",operationId).put("photoSha256",photoSha256)
        val prior=recorded[before.row.id]
        if(prior!=null){
            check(decode(prior.getJSONObject("before"))==before&&prior.getInt("revision")==revision&&
                prior.getString("operationId")==operationId&&prior.getString("photoSha256")==photoSha256){
                "Önceki kurtarma kaydı farklı. Fiş kaldırılmadı."
            }
            return@withLock
        }
        val corrected=retired(root)+before.row.id
        root.put("version",1).put("corrected",JSONArray(corrected.sorted()))
        val history=root.optJSONArray("restoredCancellations")?:JSONArray()
        history.put(entry);root.put("restoredCancellations",history)
        write(ctx,root)
    }
    internal fun rememberRestoredEdit(ctx:Context,before:Located,after:Located,revision:Int,operationId:String,photoSha256:String)=DataFiles.withLock {
        check(TeamRestoreGate.paused(ctx)){"Bu işlem yalnız geri yükleme sonrası kullanılabilir."}
        validateLocation(before);validateLocation(after)
        require(before.row.id==after.row.id&&before.row.image==after.row.image&&before!=after)
        require(revision>=2&&operationId.matches(Regex("[a-f0-9]{32}"))&&hash(photoSha256))
        val root=read(ctx)
        check(journal(root)==null){"Önce bekleyen fiş düzeltmesini tamamlayın."}
        val prior=restoredEdits(root)[before.row.id to revision]
        if(prior!=null){
            check(decode(prior.getJSONObject("before"))==before&&decode(prior.getJSONObject("after"))==after&&
                prior.getString("operationId")==operationId&&prior.getString("photoSha256")==photoSha256){
                "Önceki kurtarma kaydı farklı. Fiş değiştirilmedi."
            }
            return@withLock
        }
        val corrected=retired(root)+before.row.id
        root.put("version",1).put("corrected",JSONArray(corrected.sorted()))
        val history=root.optJSONArray("restoredEdits")?:JSONArray()
        history.put(JSONObject().put("before",encode(before)).put("after",encode(after))
            .put("revision",revision).put("operationId",operationId).put("photoSha256",photoSha256))
        root.put("restoredEdits",history)
        write(ctx,root)
    }
    private fun write(ctx:Context,root:JSONObject) {
        journal(root)
        DataFiles.writeText(ctx,FILE,root.toString())
        mutableChanges.value=mutableChanges.value+1
    }
    private fun current(ctx:Context,id:String)=ExpenseStore.load(ctx).flatMap{(key,rows)->rows.filter{it.id==id}.map{key to it}}
    private fun applied(ctx:Context,j:Journal):Boolean {
        val rows=current(ctx,j.before.row.id)
        return if(j.after==null)rows.isEmpty() else rows==listOf(j.after.key to j.after.row)
    }
    private fun photo(ctx:Context,loc:Located):String {
        val file=DataFiles.resolve(ctx,"receipts/${loc.row.image}")
        check(file.isFile&&file.length() in 1L..8L*1024*1024){"Orijinal fiş fotoğrafı eksik veya okunamıyor."}
        val sha=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->
            val buffer=ByteArray(8192)
            while(true){val n=input.read(buffer);if(n<0)break;sha.update(buffer,0,n)}
        }
        return sha.digest().joinToString(""){"%02x".format(it.toInt() and 0xff)}
    }
    private fun validateLocal(ctx:Context,j:Journal,allowApplied:Boolean) {
        val state=Store.load(ctx)
        for(loc in listOfNotNull(j.before,j.after)){
            require(resolveProject(state,loc.row.project)!=null){"Yerel proje eşleşmesi belirsiz."}
            if(!j.localFirst||!applied(ctx,j))TeamCorrectionSync.checkLedgerInvoice(ctx,state,loc.row.project,loc.date)
        }
        check(photo(ctx,j.before)==j.photoHash){"Fişin orijinal fotoğrafı değişti."}
        check(current(ctx,j.before.row.id)==listOf(j.before.key to j.before.row)||allowApplied&&applied(ctx,j)){
            "Telefondaki fiş farklı, eksik veya tekrarlı. Kayıt üzerine yazılmadı."
        }
    }
    private fun applyLocal(ctx:Context,j:Journal)=DataFiles.withLock{
        validateLocal(ctx,j,true)
        if(applied(ctx,j))return@withLock
        val weeks=ExpenseStore.load(ctx).toMutableMap()
        weeks[j.before.key]=weeks[j.before.key].orEmpty().filterNot{it.id==j.before.row.id}
        if(j.after!=null)weeks[j.after.key]=(weeks[j.after.key].orEmpty()+j.after.row).sortedBy{it.day}
        ExpenseStore.save(ctx,weeks)
    }
    /** Stage before the first network call; same exact operation can resume. */
    internal fun stage(ctx:Context,url:String?,before:Located,replacement:Expense?,localFirst:Boolean=false)=DataFiles.withLock{
        validateLocation(before)
        val after=replacement?.let{
            val date=TeamImport.date(it.receiptDate)
            Located(date,it.copy(day=date.dayOfWeek.value-1)).also(::validateLocation)
        }
        require(after==null||after.row.id==before.row.id&&after.row.image==before.row.image){"Orijinal fiş fotoğrafı değiştirilemez."}
        val root=read(ctx)
        val existing=journal(root)
        if(existing!=null){
            check(existing.before==before&&existing.after==after&&existing.url==url){"Önce yarım kalan fiş düzeltmesini tamamlayın."}
            if(existing.localFirst)applyLocal(ctx,existing)
            return@withLock
        }
        if(after==before)return@withLock
        val j=Journal(url?.let(TeamApi::normalizeUrl),before,after,photo(ctx,before),null,null,null,localFirst=localFirst)
        validateLocal(ctx,j,false)
        val corrected=retired(root)
        root.put("version",1).put("corrected",JSONArray(corrected.toList()))
            .put("pending",JSONObject().put("url",j.url?:JSONObject.NULL).put("before",encode(before)).put("after",after?.let(::encode)?:JSONObject.NULL)
                .put("photoHash",j.photoHash).put("localFirst",localFirst))
        write(ctx,root)
        if(localFirst)applyLocal(ctx,j)
    }
    fun canDiscardQueued(ctx:Context):Boolean=DataFiles.withLock{
        journal(read(ctx))?.let{it.request==null&&!it.localFirst}==true
    }
    fun discardQueued(ctx:Context)=DataFiles.withLock{
        TeamCorrectionSync.beginReceiptCorrection(ctx)
        try {
            val root=read(ctx)
            check(journal(root)?.let{it.request==null&&!it.localFirst}==true){"Gönderilmiş fiş düzeltmesi önce portalda doğrulanmalı."}
            root.remove("pending");write(ctx,root)
        }finally{TeamCorrectionSync.endReceiptCorrection()}
    }
    private fun requireOriginalPresent(ctx:Context,j:Journal) {
        check(current(ctx,j.before.row.id)==listOf(j.before.key to j.before.row)&&photo(ctx,j.before)==j.photoHash){
            "Yerel fiş değişmiş veya uygulanmış. Bekleyen işlem otomatik iptal edilemez."
        }
    }
    fun canAbandon(ctx:Context):Boolean=DataFiles.withLock {
        val j=journal(read(ctx))?:return@withLock false
        !j.localFirst&&(j.request==null||runCatching{requireOriginalPresent(ctx,j)}.isSuccess)
    }
    internal fun stageAbandon(ctx:Context)=DataFiles.withLock {
        val root=read(ctx)
        val j=requireNotNull(journal(root)){"Bekleyen fiş düzeltmesi yok."}
        check(!j.localFirst){"Fiş değişikliği telefona kaydedildi."}
        if(j.request==null){root.remove("pending");write(ctx,root);return@withLock}
        requireOriginalPresent(ctx,j)
        root.getJSONObject("pending").put("abandoning",true)
        write(ctx,root)
    }
    private fun remoteProject(state:AppState,loc:Located,bindings:List<TeamProjectKeys.Binding>):String {
        val project=resolveProject(state,loc.row.project)
            ?:error("Yerel proje bağlantısı belirsiz.")
        return bindings.singleOrNull{TeamProjectKeys.matches(project,it)}?.projectId
            ?:error("Proje portal ile kesin eşleşmemiş. Katalog eşitlemesini kontrol edin.")
    }
    private fun checkOriginal(j:Journal,original:JSONObject,worker:String,project:String,revision:Int) {
        check(original.getString("id")==source(j.before.row.id)&&original.getString("workerId")==worker&&
            original.getString("projectId")==project&&original.getString("receiptDate")==j.before.date.toString()&&
            original.getLong("amountCents")==cents(j.before.row.amount)&&original.getString("category")==j.before.row.category&&
            original.getInt("revision")==revision&&original.getString("photoSha256")==j.photoHash&&
            original.getString("status") in setOf("approved","imported")){"Sunucudaki eski fiş telefondaki kayıtla uyuşmuyor."}
    }
    private fun checkOperation(j:Journal,op:JSONObject,request:JSONObject,allowedStates:Set<String> = setOf("prepared","completed")){
        require(op.getString("id").matches(Regex("[a-f0-9]{32}"))&&op.getString("state") in allowedStates)
        checkOriginal(j,op.getJSONObject("original"),requireNotNull(j.workerId),requireNotNull(j.oldProjectId),request.getInt("revision"))
        val change=op.getJSONObject("change")
        check(request.keys().asSequence().toSet()==change.keys().asSequence().toSet()&&request.keys().asSequence().all{k->
            if(k=="amount")cents(request.getDouble(k))==cents(change.getDouble(k))
            else request.getString(k)==change.getString(k)
        }){"Sunucudaki düzeltme isteği farklı."}
    }
    private fun checkResult(j:Journal,receipt:JSONObject,request:JSONObject){
        val after=j.after
        val expected=after?:j.before
        check(receipt.getString("id")==source(j.before.row.id)&&receipt.getString("workerId")==j.workerId&&
            receipt.getInt("revision")==request.getInt("revision")+1&&receipt.optBoolean("confirmed")&&
            receipt.getString("status")== (if(after==null)"cancelled" else "imported")){"Fiş düzeltme sonucu doğrulanamadı."}
        check(receipt.getString("projectId")== (if(after==null)j.oldProjectId else request.getString("projectId")))
        check(receipt.getString("receiptDate")==expected.date.toString()&&cents(receipt.getDouble("amount"))==cents(expected.row.amount)&&
            receipt.getString("category")==expected.row.category){"Fişin tamamlanan bilgileri uyuşmuyor."}
    }
    private fun checkAbandonedResult(j:Journal,result:JSONObject,request:JSONObject){
        val id=source(j.before.row.id)
        val op=result.getJSONObject("correction")
        checkOperation(j,op,request,setOf("abandoned"))
        val old=op.getJSONObject("original")
        val row=result.getJSONObject("receipt")
        val oldStatus=old.getString("status")
        val status=row.getString("status")
        check(row.getString("id")==id&&row.getString("workerId")==j.workerId&&
            row.getString("projectId")==j.oldProjectId&&row.getString("receiptDate")==j.before.date.toString()&&
            cents(row.getDouble("amount"))==cents(j.before.row.amount)&&row.getString("category")==j.before.row.category&&
            row.optBoolean("confirmed")&&row.getInt("revision")==request.getInt("revision")+1&&
            (status==oldStatus||oldStatus=="approved"&&status=="imported")&&
            result.getString("photoSha256")==j.photoHash){"İptal sonucu eski fişle uyuşmuyor."}
    }
    private suspend fun finishAbandon(ctx:Context,api:Transport,j:Journal):Boolean {
        check(j.abandoning&&j.url==api.url)
        val request=requireNotNull(j.request)
        DataFiles.withLock{requireOriginalPresent(ctx,j)}
        val id=source(j.before.row.id)
        api.requireCurrent()
        val result=api.json("/api/admin/receipts/$id/abandon-correction","POST",request)
        checkAbandonedResult(j,result,request)
        DataFiles.withLock {
            api.requireCurrent()
            requireOriginalPresent(ctx,j)
            val root=read(ctx)
            check(journal(root)?.abandoning==true)
            root.remove("pending")
            write(ctx,root)
        }
        return true
    }
    suspend fun abandonFromWerkbon(ctx:Context):Unit=mutex.withLock {
        withContext(Dispatchers.IO){
            val j=DataFiles.withLock{journal(read(ctx))}?:return@withContext
            TeamCorrectionSync.beginReceiptCorrection(ctx)
            try{
                check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
                if(j.request==null){stageAbandon(ctx);return@withContext}
                val session=TeamCredentials.load(ctx)?:error("İptali doğrulamak için kayıtlı Ekip portalına bağlanın.")
                check(session.url==j.url){"Bekleyen fiş başka bir portal bağlantısına ait."}
                check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
                stageAbandon(ctx)
                finishAbandon(ctx,live(ctx,session),requireNotNull(journal(read(ctx))))
            }finally{TeamCorrectionSync.endReceiptCorrection()}
        }
    }
    private suspend fun finish(ctx:Context,api:Transport):Boolean {
        var j=DataFiles.withLock{journal(read(ctx))}?:return false
        check(j.url==null||j.url==api.url){"Bekleyen fiş başka bir portal bağlantısına ait."}
        check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
        api.requireCurrent()
        if(j.abandoning)return finishAbandon(ctx,api,j)
        if(j.localFirst)applyLocal(ctx,j)
        val id=source(j.before.row.id)
        val bindings=TeamProjectKeys.parse(api.json("/api/admin/apk-project-links").getJSONArray("links"))
        val state=Store.load(ctx)
        val oldProject=remoteProject(state,j.before,bindings)
        val targetProject=j.after?.let{remoteProject(state,it,bindings)}
        if(j.request==null){
            val lookup=api.json("/api/admin/receipts/$id/werkbon")
            val row=lookup.getJSONObject("receipt")
            val worker=row.getString("workerId")
            val revision=row.getInt("revision")
            check(row.getString("id")==id&&row.optBoolean("confirmed")&&row.getString("status") in setOf("approved","imported")&&
                row.getString("projectId")==oldProject&&row.getString("receiptDate")==j.before.date.toString()&&
                cents(row.getDouble("amount"))==cents(j.before.row.amount)&&row.getString("category")==j.before.row.category&&
                lookup.getString("photoSha256")==j.photoHash){"Portal ve telefondaki fiş farklı. Eski bilgi üzerine yazılmadı."}
            check(lookup.isNull("correction")){"Bu fiş için sunucuda başka bir bekleyen düzeltme var."}
            check(lookup.isNull("blockedReason")){lookup.getString("blockedReason")}
            val request=JSONObject().put("revision",revision).put("photoSha256",j.photoHash)
            val after=j.after
            if(after==null)request.put("action","cancel").put("reason","Yönetici fişi Werkbon’dan iptal etti.")
            else request.put("action","edit").put("reason","").put("projectId",requireNotNull(targetProject))
                .put("amount",after.row.amount).put("receiptDate",after.date.toString()).put("category",after.row.category)
            DataFiles.withLock{
                api.requireCurrent()
                validateLocal(ctx,j,j.localFirst)
                val root=read(ctx)
                root.getJSONObject("pending").put("url",api.url).put("request",request).put("workerId",worker).put("oldProjectId",oldProject)
                write(ctx,root)
                j=requireNotNull(journal(root))
            }
        }
        val request=requireNotNull(j.request)
        check(j.oldProjectId==oldProject&& (j.after==null||request.getString("projectId")==targetProject)){"Proje bağlantısı değişti."}
        api.requireCurrent()
        DataFiles.withLock{validateLocal(ctx,j,true)}
        // Replaying the same prepare is the authoritative status check, including
        // a lost completion response. No new revision is accepted on retry.
        val op=api.json("/api/admin/receipts/$id/prepare-correction","POST",request).getJSONObject("correction")
        checkOperation(j,op,request)
        DataFiles.withLock{
            api.requireCurrent()
            if(op.getString("state")=="prepared")applyLocal(ctx,j)
            else check(applied(ctx,j)){"Sunucu işlemi tamamlamış ancak telefon kaydı farklı. Otomatik üzerine yazılmadı."}
        }
        val result=api.json("/api/admin/receipt-corrections/${op.getString("id")}/complete","POST",JSONObject().put("revision",request.getInt("revision")))
        val completed=result.getJSONObject("correction")
        checkOperation(j,completed,request)
        check(completed.getString("id")==op.getString("id")&&completed.getString("state")=="completed")
        checkResult(j,result.getJSONObject("receipt"),request)
        check(result.getString("photoSha256")==j.photoHash){"Sunucudaki fiş görseli uyuşmuyor."}
        DataFiles.withLock{
            api.requireCurrent()
            validateLocal(ctx,j,true)
            check(applied(ctx,j)){"Telefon fişi değişti; işlem günlüğü korundu."}
            val root=read(ctx)
            root.put("corrected",JSONArray((retired(root)+j.before.row.id).sorted()))
            root.remove("pending")
            write(ctx,root)
        }
        return true
    }
    suspend fun resume(ctx:Context,session:TeamConnection):Boolean=resumeUsing(ctx,live(ctx,session))
    internal suspend fun resumeUsing(ctx:Context,api:Transport):Boolean=mutex.withLock{
        withContext(Dispatchers.IO){
            if(!pending(ctx))return@withContext false
            TeamCorrectionSync.beginReceiptCorrection(ctx)
            try{finish(ctx,api)}finally{TeamCorrectionSync.endReceiptCorrection()}
        }
    }
    /** A restored snapshot must never create/replay a remote mutation automatically.
     * Close only an already terminal exact operation whose saved local outcome agrees.
     * Keep the overall restore gate paused for the remaining catalog/work/receipt review. */
    suspend fun verifyRestored(ctx:Context,session:TeamConnection):Boolean=verifyRestoredUsing(ctx,live(ctx,session))
    internal suspend fun verifyRestoredUsing(ctx:Context,api:Transport):Boolean=mutex.withLock{
        withContext(Dispatchers.IO){
            check(TeamRestoreGate.paused(ctx)){"Bu kontrol yalnız geri yüklenen yedek içindir."}
            val j=DataFiles.withLock{journal(read(ctx))}?:return@withContext false
            check(j.url==api.url){"Yedekteki fiş başka bir portal bağlantısına ait."}
            val request=j.request?:error("Yedekte gönderim sürümü yok. Güncel fişi portal ile karşılaştırmadan işlem kapatılamaz.")
            TeamCorrectionSync.beginReceiptCorrection(ctx)
            try {
                api.requireCurrent()
                val id=source(j.before.row.id)
                val revision=request.getInt("revision")
                val result=api.json("/api/admin/receipts/$id/corrections/$revision")
                val op=result.getJSONObject("correction")
                checkOperation(j,op,request,setOf("prepared","completed","abandoned"))
                val status=op.getString("state")
                check(status!="prepared"){"Portal düzeltmesi hâlâ bekliyor. Yedekten otomatik gönderim yapılmadı."}
                check(result.getString("photoSha256")==j.photoHash){"Sunucudaki fiş görseli uyuşmuyor."}
                if(status=="abandoned")checkAbandonedResult(j,result,request)
                else {
                    check(!j.abandoning){"Portal tamamlamış ancak yedekte iptal isteği var. Elle karşılaştırma gerekli."}
                    checkResult(j,result.getJSONObject("receipt"),request)
                }
                // Validate project identity without any publication or catalog modification.
                val bindings=TeamProjectKeys.parse(api.json("/api/admin/apk-project-links").getJSONArray("links"))
                DataFiles.withLock{
                    api.requireCurrent()
                    check(TeamRestoreGate.paused(ctx))
                    val state=Store.load(ctx)
                    check(remoteProject(state,j.before,bindings)==j.oldProjectId)
                    if(j.after!=null)check(remoteProject(state,j.after,bindings)==request.getString("projectId"))
                    check(photo(ctx,j.before)==j.photoHash){"Yedekteki orijinal fotoğraf farklı."}
                    if(status=="abandoned")requireOriginalPresent(ctx,j)
                    else check(applied(ctx,j)){"Portal işlemi tamamlamış ama yedekteki fiş sonucu farklı. Eski kayıt otomatik değiştirilmedi."}
                    val root=read(ctx)
                    if(status=="completed")root.put("corrected",JSONArray((retired(root)+j.before.row.id).sorted()))
                    root.remove("pending")
                    write(ctx,root)
                }
                true
            }finally{TeamCorrectionSync.endReceiptCorrection()}
        }
    }
    suspend fun changeFromWerkbon(ctx:Context,before:Located,replacement:Expense?) {
        withContext(Dispatchers.IO){
            DataFiles.withLock{
                check(!TeamRestoreGate.paused(ctx)){TeamRestoreGate.MESSAGE}
                TeamCorrectionSync.requireOwnerLedgerWrite()
                stage(ctx,TeamCredentials.load(ctx)?.url,before,replacement,localFirst=true)
            }
        }
    }
}
