package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Owner can clear terminal messages from the APK's history view without deleting
 * accounting data, portal audit, source tombstones, or open correction requests.
 * Dismissals are scoped to a portal and the exact message revision. A newer
 * rejection/cancellation is visible again. No credentials or message contents stored.
 */
internal object TeamHistoryDismissals {
    const val FILE="werkbon_team_history_dismissals.json"
    private val mutableChanges=MutableStateFlow(0L)
    val changes:StateFlow<Long> = mutableChanges

    internal fun key(kind:String,row:JSONObject):String? {
        val status=row.optString("status")
        if(kind !in setOf("work","whatsapp")||status !in setOf("cancelled","rejected"))return null
        val id=runCatching{TeamApi.id(row.getString("id"))}.getOrNull()?:return null
        val revision=row.optInt("revision",0)
        if(revision<=0)return null
        return "$kind:$id:$status:$revision"
    }
    private fun read(ctx:Context):JSONObject {
        val raw=JSONObject(DataFiles.readText(ctx,FILE)?:"{}")
        if(raw.length()==0)return JSONObject().put("version",1).put("portals",JSONObject())
        require(raw.getInt("version")==1)
        val portals=raw.getJSONObject("portals")
        var count=0
        for(url in portals.keys().asSequence()){
            require(TeamApi.normalizeUrl(url)==url)
            val keys=portals.getJSONObject(url)
            for(k in keys.keys().asSequence()){
                require(k.matches(Regex("(work|whatsapp):[A-Za-z0-9_-]{1,120}:(cancelled|rejected):[1-9][0-9]{0,9}")))
                require(keys.getBoolean(k))
                count++
            }
        }
        require(count<=50000)
        return raw
    }
    fun validate(ctx:Context){DataFiles.withLock{read(ctx)}}
    fun visible(ctx:Context,url:String,kind:String,rows:List<JSONObject>):List<JSONObject> = DataFiles.withLock{
        val hidden=read(ctx).getJSONObject("portals").optJSONObject(TeamApi.normalizeUrl(url))
        rows.filter{row->key(kind,row)?.let{hidden?.has(it)!=true}?:true}
    }
    fun dismiss(ctx:Context,url:String,records:List<Pair<String,JSONObject>>) = DataFiles.withLock{
        require(records.isNotEmpty())
        val normalized=TeamApi.normalizeUrl(url)
        val identities=records.map{(kind,row)->requireNotNull(key(kind,row)){"Yalnız iade/iptal geçmişi temizlenebilir."}}
        val raw=read(ctx)
        val portals=raw.getJSONObject("portals")
        val keys=portals.optJSONObject(normalized)?:JSONObject()
        identities.forEach{keys.put(it,true)}
        portals.put(normalized,keys)
        require(portals.keys().asSequence().sumOf{portals.getJSONObject(it).length()}<=50000){"Geçmiş temizleme sınırına ulaşıldı."}
        DataFiles.writeText(ctx,FILE,raw.toString())
        mutableChanges.value=mutableChanges.value+1
    }
}
