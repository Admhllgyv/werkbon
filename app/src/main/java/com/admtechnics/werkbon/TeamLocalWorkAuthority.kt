package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Manager decisions belong to the phone. A marker is written before modifying the
 * local ledger, so removal can never allow a stale portal submission to return.
 * A marker alone never deletes anything: the actual WeekStore row is authoritative.
 * Both files are read/written under DataFiles' lock and included in the backup.
 */
internal object TeamLocalWorkAuthority {
    const val FILE="werkbon_apk_work_authority.json"
    private val mutableChanges=MutableStateFlow(0L)
    val changes:StateFlow<Long> = mutableChanges
    private fun read(ctx:Context):JSONObject{
        val raw=JSONObject(DataFiles.readText(ctx,FILE)?:"{}")
        if(raw.length()==0)return JSONObject().put("version",1).put("sources",JSONObject())
        require(raw.getInt("version")==1)
        val sources=raw.getJSONObject("sources")
        for(source in sources.keys().asSequence()){
            require(source.startsWith("team:"))
            TeamApi.id(source.removePrefix("team:"))
            val marker=sources.getJSONObject(source)
            require(marker.getString("week").matches(Regex("[0-9]{4}-W[0-9]{1,2}")))
            val url=marker.getString("url")
            require(url.isBlank()||TeamApi.normalizeUrl(url)==url)
            if(marker.has("legacy"))marker.getJSONObject("legacy")
            if(marker.has("incoming"))marker.getJSONObject("incoming")
        }
        return raw
    }
    fun validate(ctx:Context){DataFiles.withLock{read(ctx)}}
    fun decided(ctx:Context,source:String):Boolean=DataFiles.withLock{read(ctx).getJSONObject("sources").has(source)}
    fun sources(ctx:Context,url:String):Set<String> = DataFiles.withLock{
        val rows=read(ctx).getJSONObject("sources")
        rows.keys().asSequence().filter{source->rows.getJSONObject(source).getString("url").let{it.isBlank()||it==url}}.toSet()
    }
    fun matchesPortal(ctx:Context,source:String,url:String):Boolean=DataFiles.withLock{ !decided(ctx,source)||source in sources(ctx,url) }
    fun retired(ctx:Context,url:String):Set<String> = DataFiles.withLock{
        val present=WeekStore.load(ctx).values.flatten().map{it.sourceId}.toSet()
        sources(ctx,url)-present
    }
    private fun mark(ctx:Context,source:String,week:String,url:String,legacy:JSONObject?=null,incoming:JSONObject?=null)=DataFiles.withLock{
        require(source.startsWith("team:"))
        TeamApi.id(source.removePrefix("team:"))
        val raw=read(ctx)
        val sources=raw.getJSONObject("sources")
        val existing=sources.optJSONObject(source)
        val normalized=url.takeIf{it.isNotBlank()}?.let(TeamApi::normalizeUrl).orEmpty()
        val marker=existing?:JSONObject().put("week",week).put("url",normalized)
        check(normalized.isBlank()||marker.optString("url").isBlank()||marker.optString("url")==normalized){"Gönderim farklı bir Ekip sunucusuna ait."}
        if(marker.optString("url").isBlank()&&normalized.isNotBlank())marker.put("url",normalized)
        if(legacy!=null)marker.put("legacy",legacy)
        if(incoming!=null&&!marker.has("incoming"))marker.put("incoming",incoming)
        sources.put(source,marker)
        DataFiles.writeText(ctx,FILE,raw.toString())
        mutableChanges.value=mutableChanges.value+1
    }
    internal fun remember(ctx:Context,before:TeamCorrectionSync.Located,url:String="",legacy:JSONObject?=null)=
        mark(ctx,before.row.sourceId,before.key,url,legacy)
    private fun sourceOf(record:JSONObject)="team:"+TeamApi.id(record.getString("id"))
    private fun validateNew(ctx:Context,date:LocalDate,entry:WorkEntry,rows:List<WorkEntry>){
        val state=Store.load(ctx)
        require(state.workers.count{it.name==entry.worker&&it.isField(date)}==1){"Etkin saha çalışanını seçin."}
        require(state.projects.count{!it.archived&&TeamProjectKeys.label(it)==entry.project}==1){"Etkin projeyi seçin."}
        require(entry.start in 0..1439&&entry.end in 0..1439&&entry.pause in 0..720&&entry.end-entry.start>entry.pause){"Saatleri kontrol edin."}
        TeamCorrectionSync.checkLedgerInvoice(ctx,state,entry.project,date)
        check(rows.none{it.day==entry.day&&it.worker==entry.worker&&it.start<entry.end&&entry.start<it.end}){"Bu saatler başka bir yerel kayıtla çakışıyor. Mevcut çalışmayı kontrol edin."}
    }
    /** Explicit manager review and verified automatic imports share this local transaction.
     * The remote submission's approval status is not a permission or a write prerequisite. */
    fun acceptIncoming(ctx:Context,url:String,record:JSONObject,date:LocalDate,draft:WorkEntry):TeamImport.Result=DataFiles.withLock{
        TeamCorrectionSync.requireOwnerLedgerWrite()
        TeamCorrectionSync.adoptLegacyForAuthority(ctx)
        require(record.optString("status") in setOf("draft","submitted","approved","imported","rejected")){"Bu gönderim iptal edilmiş."}
        val source=sourceOf(record)
        check(matchesPortal(ctx,source,url)){"Gönderim farklı bir Ekip sunucusuna ait."}
        val weeks=WeekStore.load(ctx).toMutableMap()
        val found=weeks.flatMap{(key,rows)->rows.filter{it.sourceId==source}.map{key to it}}
        check(found.size<=1){"Aynı kaynak birden fazla yerel kayıtta var."}
        if(found.isNotEmpty())return@withLock TeamImport.Result(false,found.single().first)
        check(!decided(ctx,source)){"Bu gönderim APK'da silindi; tekrar aktarılmaz."}
        val key=TeamImport.weekKey(date)
        val entry=draft.copy(day=date.dayOfWeek.value-1,sourceId=source)
        val rows=weeks[key].orEmpty()
        validateNew(ctx,date,entry,rows)
        weeks[key]=rows+entry
        WeekStore.save(ctx,weeks)
        // The persisted source prevents duplication even if the device stops here.
        mark(ctx,source,key,url,incoming=record)
        TeamImport.Result(true,key)
    }
    /** A dismissed incoming message is a durable local decision, not a remote delete request. */
    fun discardIncoming(ctx:Context,url:String,record:JSONObject)=DataFiles.withLock{
        val source=sourceOf(record)
        check(matchesPortal(ctx,source,url)){"Gönderim farklı bir Ekip sunucusuna ait."}
        check(WeekStore.load(ctx).values.flatten().none{it.sourceId==source}){"Bu çalışma APK'ya kayıtlı. Onaylı bölümünden silin."}
        val date=TeamImport.date(record.getString("workDate"))
        mark(ctx,source,TeamImport.weekKey(date),url,incoming=record)
    }
    /** Ekip's manager add button writes to the same local ledger as Werkbon. */
    fun addManual(ctx:Context,date:LocalDate,draft:WorkEntry):TeamImport.Result=DataFiles.withLock{
        TeamCorrectionSync.requireOwnerLedgerWrite()
        TeamCorrectionSync.adoptLegacyForAuthority(ctx)
        val key=TeamImport.weekKey(date)
        val entry=draft.copy(day=date.dayOfWeek.value-1,sourceId="")
        val weeks=WeekStore.load(ctx).toMutableMap()
        val rows=weeks[key].orEmpty()
        validateNew(ctx,date,entry,rows)
        weeks[key]=rows+entry
        WeekStore.save(ctx,weeks)
        TeamImport.Result(true,key)
    }
    fun change(ctx:Context,before:TeamCorrectionSync.Located,replacement:WorkEntry?)=DataFiles.withLock{
        TeamCorrectionSync.requireOwnerLedgerWrite()
        val old=before.row
        require(old.sourceId.startsWith("team:")&&old.day==before.date.dayOfWeek.value-1)
        TeamApi.id(old.sourceId.removePrefix("team:"))
        val weeks=WeekStore.load(ctx).toMutableMap()
        val found=weeks.flatMap{(key,rows)->rows.filter{it.sourceId==old.sourceId}.map{key to it}}
        check(found==listOf(before.key to old)){"Çalışma değişmiş. Güncel kaydı yeniden açın."}
        if(replacement==old)return@withLock
        val state=Store.load(ctx)
        // Only local bookkeeping integrity is checked, never a portal account, approval or response.
        TeamCorrectionSync.checkLedgerInvoice(ctx,state,old.project,before.date)
        if(replacement!=null){
            require(replacement.sourceId==old.sourceId&&replacement.day==old.day&&replacement.worker==old.worker)
            require(replacement.start in 0..1439&&replacement.end in 0..1439&&replacement.pause in 0..720&&replacement.end-replacement.start>replacement.pause){"Saatleri kontrol edin."}
            require(replacement.project==old.project||state.projects.any{!it.archived&&TeamProjectKeys.label(it)==replacement.project}){"Etkin proje seçin."}
            TeamCorrectionSync.checkLedgerInvoice(ctx,state,replacement.project,before.date)
            check(weeks[before.key].orEmpty().none{it.sourceId!=old.sourceId&&it.day==replacement.day&&it.worker==replacement.worker&&it.start<replacement.end&&replacement.start<it.end}){"Bu saatler başka bir yerel kayıtla çakışıyor."}
        }
        // A crash before the local save leaves the old row intact, not deleted.
        val url=runCatching{TeamCredentials.load(ctx)?.url}.getOrNull().orEmpty()
        remember(ctx,before,url)
        val rows=weeks[before.key].orEmpty().toMutableList()
        val index=rows.indexOf(old)
        check(index>=0)
        rows.removeAt(index)
        if(replacement!=null)rows.add(index,replacement)
        weeks[before.key]=rows
        WeekStore.save(ctx,weeks)
    }
}
