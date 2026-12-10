package com.admtechnics.werkbon

import org.json.JSONArray
import java.security.MessageDigest
import java.util.Locale

/** Shared project identity for catalog sync, imports and signed PDFs. */
internal object TeamProjectKeys {
    data class Binding(val key: String, val projectId: String, val code: String, val name: String, val customer: String, val active: Boolean = true)
    private fun norm(s: String) = s.trim().uppercase(Locale.ROOT)
    private fun hash(s: String) = MessageDigest.getInstance("SHA-256")
        .digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    fun label(p: Project) = "${p.code} - ${p.name}"
    fun legacy(p: Project) = hash(norm(p.code)+"|"+norm(p.customerName))
    fun distinct(p: Project) = hash("adm-project-v2|" + listOf(norm(p.code),norm(p.customerName),norm(p.name))
        .joinToString("|") { "${it.length}:$it" })
    fun matches(identity:ProjectIdentity,b:Binding)=norm(identity.code)==norm(b.code)&&
        norm(identity.customerName)==norm(b.customer)&&norm(identity.name)==norm(b.name)
    fun matches(p:Project,b:Binding)=p.identities().any{matches(it,b)}

    fun parse(rows: JSONArray): List<Binding> = (0 until rows.length()).map { i ->
        val r=rows.getJSONObject(i)
        Binding(r.getString("sourceKey"),r.getString("projectId"),r.getString("code"),r.getString("name"),r.getString("customerName"),r.optBoolean("active",true))
    }

    /** Preserve any exact existing binding. Never give its key to a differently named project. */
    fun plan(projects: List<Project>, bindings: List<Binding>): Map<String,String> {
        val labels=projects.map(::label)
        require(labels.map(::norm).toSet().size==labels.size) {
            "Aynı kod ve adlı projeler var. Saat kayıtlarını güvenle ayırmak için proje listesini kontrol edin."
        }
        require(bindings.map { it.key }.toSet().size==bindings.size &&
            bindings.map { it.projectId }.toSet().size==bindings.size) { "Sunucu proje bağlantıları tekrarlı." }
        val reserved=bindings.associateBy { it.key }
        val counts=projects.groupingBy(::legacy).eachCount()
        val used=hashSetOf<String>()
        val result=linkedMapOf<String,String>()
        for(p in projects) {
            val existing=bindings.filter { matches(p,it) }
            require(existing.size<=1) { "Sunucuda aynı proje için birden fazla bağlantı var: ${label(p)}" }
            val oldKey=legacy(p)
            val key=existing.singleOrNull()?.key ?: if(counts[oldKey]==1 && oldKey !in reserved) oldKey else distinct(p)
            require(Regex("[a-f0-9]{64}").matches(key)) { "Proje bağlantı kimliği geçersiz: ${label(p)}" }
            require(reserved[key]?.let { matches(p,it) } != false && used.add(key)) {
                "Proje bağlantısı başka bir kayda ait: ${label(p)}. Eski kayıtlar korunuyor."
            }
            result[label(p)]=key
        }
        return result
    }

    fun boundKey(project: Project,bindings: List<Binding>): String {
        val match=bindings.singleOrNull { matches(project,it) }
            ?: throw IllegalStateException("İmza için önce projeleri siteye eşitleyin; proje bağlantısı yok veya belirsiz.")
        require(Regex("[a-f0-9]{64}").matches(match.key)) { "İmza proje kimliği geçersiz." }
        return match.key
    }
}
