package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Durable inbox of work messages already received by this APK.
 * It is NOT the work ledger: only an actual WeekStore row counts as work.
 * A later missing server response never erases a message from the inbox;
 * only a local acceptance or discard removes it from the review list.
 * Scope by the authenticated portal URL. Do not retain tokens or full API responses.
 */
internal object TeamWorkInbox {
    const val FILE="werkbon_team_work_inbox.json"
    private const val MAX_ROWS=10000
    private val mutableChanges=MutableStateFlow(0L)
    val changes:StateFlow<Long> = mutableChanges
    private val statuses=setOf("submitted","approved")
    private val fields=listOf("id","workerId","workerName","workDate","projectId","projectCode","projectName",
        "projectCity","start","end","breakMinutes","note","status","automaticImport","revision","updatedAt")
    private fun validateRow(row:JSONObject){
        require(row.keys().asSequence().all{it in fields})
        TeamApi.id(row.getString("id"))
        TeamApi.id(row.getString("workerId"))
        TeamApi.id(row.getString("projectId"))
        require(row.getString("status") in statuses&&row.getInt("revision")>=1)
        TeamImport.date(row.getString("workDate"))
        val start=TeamImport.minutes(row.getString("start"))
        val end=TeamImport.minutes(row.getString("end"))
        val pause=row.getInt("breakMinutes")
        require(pause in 0..720&&end-start>pause)
        require(row.optString("note").length<=2000)
        require(listOf("workerName","projectCode","projectName","projectCity").all{row.optString(it).length<=500})
    }
    private fun read(ctx:Context):JSONObject{
        val raw=JSONObject(DataFiles.readText(ctx,FILE)?:"{}")
        if(raw.length()==0)return JSONObject().put("version",1).put("portals",JSONObject())
        require(raw.getInt("version")==1)
        val portals=raw.getJSONObject("portals")
        var count=0
        for(url in portals.keys().asSequence()){
            require(TeamApi.normalizeUrl(url)==url)
            val rows=portals.getJSONObject(url)
            for(id in rows.keys().asSequence()){
                val row=rows.getJSONObject(id)
                validateRow(row)
                require(id==row.getString("id"))
                count++
            }
        }
        require(count<=MAX_ROWS)
        return raw
    }
    fun validate(ctx:Context){DataFiles.withLock{read(ctx)}}
    private fun completed(ctx:Context,url:String):Set<String> =
        WeekStore.load(ctx).values.flatten().map{it.sourceId}.filter{it.startsWith("team:")}.toSet()+
            TeamLocalWorkAuthority.sources(ctx,url)
    fun pending(ctx:Context,url:String):List<JSONObject> = DataFiles.withLock{
        val normalized=TeamApi.normalizeUrl(url)
        val rows=read(ctx).getJSONObject("portals").optJSONObject(normalized)?:return@withLock emptyList()
        val done=completed(ctx,normalized)
        rows.keys().asSequence().filter{"team:"+it !in done}.map{rows.getJSONObject(it)}.toList()
            .sortedWith(compareByDescending<JSONObject>{it.getString("workDate")}.thenByDescending{it.getString("start")})
    }
    /** Each successful read is merged independently, before any subsequent network call.
     * Revision cannot move backward. Previously received messages stay reviewable offline. */
    fun receive(ctx:Context,url:String,response:JSONObject):Int=DataFiles.withLock{
        val normalized=TeamApi.normalizeUrl(url)
        val raw=read(ctx)
        val portals=raw.getJSONObject("portals")
        val rows=portals.optJSONObject(normalized)?:JSONObject()
        val before=rows.toString()
        val done=completed(ctx,normalized)
        for(id in rows.keys().asSequence().toList())if("team:"+id in done)rows.remove(id)
        val received=response.getJSONArray("entries")
        require(received.length()<=MAX_ROWS)
        var added=0
        for(i in 0 until received.length()){
            val incoming=received.getJSONObject(i)
            if(incoming.optString("status") !in statuses)continue
            val clean=JSONObject()
            for(key in fields)if(incoming.has(key))clean.put(key,incoming.get(key))
            validateRow(clean)
            val id=clean.getString("id")
            if("team:"+id in done||TeamLocalWorkAuthority.decided(ctx,"team:"+id))continue
            val previous=rows.optJSONObject(id)
            val newer=previous==null||clean.getInt("revision")>previous.getInt("revision")||
                clean.getInt("revision")==previous.getInt("revision")&&
                    previous.getString("status")=="submitted"&&clean.getString("status")=="approved"
            if(newer){rows.put(id,clean);if(previous==null)added++}
        }
        if(rows.toString()!=before){
            portals.put(normalized,rows)
            require(portals.keys().asSequence().sumOf{portals.getJSONObject(it).length()}<=MAX_ROWS)
            val payload=raw.toString()
            require(payload.toByteArray(Charsets.UTF_8).size<=8*1024*1024){"Gelen kayıt arşivi dolu. APK kayıtları korunuyor; bekleyenleri kontrol edin."}
            DataFiles.writeText(ctx,FILE,payload)
            mutableChanges.value=mutableChanges.value+1
        }
        added
    }
}
