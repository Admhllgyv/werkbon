package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONObject

/**
 * Manager decisions belong to the phone. A marker is written before modifying the
 * local ledger, so removal can never allow a stale portal submission to return.
 * A marker alone never deletes anything: the actual WeekStore row is authoritative.
 * Both files are read/written under DataFiles' lock and included in the backup.
 */
internal object TeamLocalWorkAuthority {
    const val FILE="werkbon_apk_work_authority.json"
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
    internal fun remember(ctx:Context,before:TeamCorrectionSync.Located,url:String="",legacy:JSONObject?=null)=DataFiles.withLock{
        val source=before.row.sourceId
        require(source.startsWith("team:"))
        TeamApi.id(source.removePrefix("team:"))
        val raw=read(ctx)
        val sources=raw.getJSONObject("sources")
        val existing=sources.optJSONObject(source)
        val marker=existing?:JSONObject().put("week",before.key).put("url",url.takeIf{it.isNotBlank()}?.let(TeamApi::normalizeUrl).orEmpty())
        if(marker.optString("url").isBlank()&&url.isNotBlank())marker.put("url",TeamApi.normalizeUrl(url))
        if(legacy!=null)marker.put("legacy",legacy)
        sources.put(source,marker)
        DataFiles.writeText(ctx,FILE,raw.toString())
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
