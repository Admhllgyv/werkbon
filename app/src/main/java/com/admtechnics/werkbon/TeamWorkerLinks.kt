package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONObject

/**
 * Keep pending account choices durable without authorizing an automatic payroll upload.
 * The existing confirmed keys remain compatible with older APKs and TeamWorkSync.
 */
internal object TeamWorkerLinks {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("team_apk_worker_links", Context.MODE_PRIVATE)
    private fun confirmedKey(url: String, worker: String) = "$url|$worker"
    private fun draftKey(url: String) = "draft|$url"

    @Synchronized
    fun confirmed(ctx: Context, url: String, names: List<String>): Map<String,String> =
        names.associateWith { prefs(ctx).getString(confirmedKey(url,it),"").orEmpty() }

    @Synchronized
    fun hasDraft(ctx: Context, url: String): Boolean = prefs(ctx).contains(draftKey(url))

    @Synchronized
    fun hasSavedAccount(ctx:Context,name:String):Boolean = prefs(ctx).all.any{(key,value)->
        val source=value as? String ?: return@any false
        if(key.startsWith("draft|"))runCatching{JSONObject(source).optString(name).isNotBlank()}.getOrDefault(true)
        else key.endsWith("|"+name)&&source.isNotBlank()
    }

    private fun draft(ctx: Context,url: String): Map<String,String>? {
        val raw=prefs(ctx).getString(draftKey(url),null) ?: return null
        val json=JSONObject(raw)
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    @Synchronized
    fun selection(ctx: Context,url: String,names: List<String>): Map<String,String> {
        val saved=confirmed(ctx,url,names)
        val pending=draft(ctx,url) ?: return saved
        return names.associateWith { pending[it] ?: saved[it].orEmpty() }
    }

    @Synchronized
    fun saveDraft(ctx: Context,url: String,links: Map<String,String>) {
        val json=JSONObject()
        links.forEach { (name,id) -> json.put(name,id) }
        check(prefs(ctx).edit().putString(draftKey(url),json.toString()).commit()) {
            "Hesap seçimleri telefona kaydedilemedi."
        }
    }

    /** Called only after the server returns ok=true. Retain any newer edit made meanwhile. */
    @Synchronized
    fun confirm(ctx: Context,url: String,links: Map<String,String>,optional:Set<String> = emptySet()) {
        val nonblank=links.filterValues{it.isNotBlank()}
        require(nonblank.isNotEmpty() && links.all{(name,id)->id.isNotBlank()||name in optional} && nonblank.values.toSet().size==nonblank.size) {
            "Çalışan hesapları eksik veya tekrarlı."
        }
        val p=prefs(ctx)
        val edit=p.edit()
        nonblank.forEach { (name,id) -> edit.putString(confirmedKey(url,name),id) }
        if(draft(ctx,url)==links) edit.remove(draftKey(url))
        check(edit.commit()) { "Sunucu aktarımı tamamlandı fakat eşleştirme telefona yazılamadı. Aynı seçimlerle yeniden deneyin." }
    }
}
