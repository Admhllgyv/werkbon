package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.sync.withLock

/** Builds a complete, validated APK snapshot. No local records are mutated. */
internal object TeamCatalogSync {
    private fun stable(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun projectKey(p: Project): String =
        stable(listOf(p.code.trim().uppercase(), p.customerName.trim().uppercase()).joinToString("|"))

    private fun isoDate(weekKey: String, day: Int): String {
        require(day in 0..6) { "Haftalık kayıt günü geçersiz." }
        val parts = Regex("^(\\d{4})-W(\\d{1,2})$").matchEntire(weekKey)
            ?: throw IllegalArgumentException("Haftalık kayıt tarihi geçersiz: $weekKey")
        return mondayOf(parts.groupValues[1].toInt(), parts.groupValues[2].toInt()).plusDays(day.toLong()).toString()
    }

    private fun cents(rate: Double): Int {
        require(rate.isFinite() && rate >= 0.0 && rate <= 100000.0) { "Çalışan saatlik ücreti geçersiz." }
        return Math.round(rate * 100).toInt()
    }


    /**
     * Automatic, best-effort snapshot after startup and local saves. No web record
     * is approved here: approval remains an explicit APK review action.
     * A missing one-time worker/account mapping is an explicit setup prerequisite.
     */
    private val synchronizationLock = kotlinx.coroutines.sync.Mutex()

    suspend fun synchronize(ctx: Context, state: AppState): String? =
        synchronizationLock.withLock {
            val latest = DataFiles.withLock { Store.load(ctx) }
            val session = TeamCredentials.load(ctx) ?: return@withLock null
            // A draft is not permission to change linked workers or publish rates.
            if (TeamWorkerLinks.hasDraft(ctx,session.url)) return@withLock null
            val links = TeamWorkerLinks.confirmed(ctx,session.url,latest.workers.map { it.name })
            if (links.isEmpty() || links.values.any { it.isBlank() }) return@withLock null
            val answer = publish(ctx,session,latest,links)
            "${answer.optInt("projects")} proje / ${answer.optInt("work")} çalışma"
        }

    /** Manual and automatic uploads share the same lock; selection is a fixed snapshot. */
    suspend fun synchronizeSelected(ctx: Context,session: TeamConnection,links: Map<String,String>): JSONObject =
        synchronizationLock.withLock {
            val latest = DataFiles.withLock { Store.load(ctx) }
            require(links.keys == latest.workers.map { it.name }.toSet()) {
                "Çalışan listesi değişti. Hesap seçimlerini yenileyin."
            }
            val answer = publish(ctx,session,latest,links)
            TeamWorkerLinks.confirm(ctx,session.url,links)
            answer
        }

    private suspend fun publish(ctx: Context,session: TeamConnection,state: AppState,links: Map<String,String>): JSONObject {
        val api = TeamApi(session)
        val users = api.json("/api/admin/users").optJSONArray("users")?.let { rows ->
            (0 until rows.length()).map { rows.getJSONObject(it) }
        }.orEmpty()
        val answer = api.json("/api/admin/apk-sync", "PUT", payload(ctx,state,users,links))
        require(answer.optBoolean("ok")) { "Sunucu aktarımı onaylamadı." }
        val returned = answer.optJSONArray("projectLinks")
        if (returned != null) {
            for (i in 0 until returned.length()) {
                val pair = returned.getJSONObject(i)
                val remoteId = pair.optString("id")
                val localKey = pair.optString("sourceKey")
                if (remoteId.isNotBlank() && localKey.isNotBlank()) {
                    TeamWorkSync.linkRemoteProject(ctx, session, remoteId, localKey)
                }
            }
        }
        return answer
    }

    fun payload(ctx: Context, state: AppState, users: List<JSONObject>, links: Map<String, String>): JSONObject {
        val workers = JSONArray()
        val byName = state.workers.associateBy { it.name }
        require(byName.size == state.workers.size) { "Aynı isimde birden fazla Werkbon çalışanı var." }
        val userIds = HashSet<String>()
        for (worker in state.workers) {
            val userId = links[worker.name].orEmpty()
            require(userId.isNotBlank()) { "${worker.name} için site kullanıcısını seçin." }
            require(users.any { it.optString("id") == userId && it.optBoolean("active", true) }) {
                "${worker.name} için geçerli bir site hesabı seçin."
            }
            require(userIds.add(userId)) { "İki Werkbon çalışanı aynı site hesabına bağlanamaz." }
            workers.put(JSONObject().put("name",worker.name).put("userId",userId).put("rateCents",cents(worker.rate)))
        }
        val projects = JSONArray()
        val keyByLabel = LinkedHashMap<String,String>()
        for (p in state.projects) {
            val sourceKey = projectKey(p)
            val label = "${p.code} - ${p.name}"
            require(label !in keyByLabel) { "Aynı kod ve adlı projeler var. Önce isimlerini ayırın: $label" }
            require(!keyByLabel.values.contains(sourceKey)) { "Proje kodu ve müşteri eşleşmesi tekrarlı: ${p.code} / ${p.customerName}" }
            keyByLabel[label] = sourceKey
            projects.put(JSONObject().put("sourceKey",sourceKey).put("code",p.code)
                .put("name",p.name).put("city",p.city).put("customerName",p.customerName))
        }
        val rows = JSONArray()
        for ((key, entries) in WeekStore.load(ctx)) for ((index, e) in entries.withIndex()) {
            require(byName.containsKey(e.worker)) { "Çalışma kaydındaki çalışan yok: ${e.worker}" }
            val projectKey = keyByLabel[e.project] ?: throw IllegalArgumentException("Çalışma kaydındaki proje bulunamadı: ${e.project}")
            require(e.start in 0..1439 && e.end in 1..1439 && e.end > e.start + e.pause) { "Geçersiz saat kaydı: $key" }
            val sourceId = if(e.sourceId.isNotBlank()) e.sourceId else stable("$key|$index|${e.worker}|${e.project}|${e.start}|${e.pause}|${e.end}")
            rows.put(JSONObject().put("sourceId",sourceId).put("workerName",e.worker)
                .put("projectKey",projectKey).put("workDate",isoDate(key,e.day))
                .put("start",hm(e.start)).put("end",hm(e.end)).put("breakMinutes",e.pause))
        }
        return JSONObject().put("workers",workers).put("projects",projects).put("work",rows)
    }
}
