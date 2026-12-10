package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Links are learned on a successful explicitly reviewed import.
 * No guess is made if a web employee/project matches multiple local records.
 */
internal object TeamWorkSync {
    private const val PREFS = "adm_team_links_v1"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun workerKey(session: TeamConnection, id: String) = "w|" + session.url + "|" + id
    private fun projectKey(session: TeamConnection, id: String) = "p|" + session.url + "|" + id
    private fun projectId(p: Project) = listOf(p.code, p.name, p.customerName, p.city).joinToString("|")

    fun worker(ctx: Context, session: TeamConnection, row: JSONObject, state: AppState): Worker? {
        val remote = row.optString("workerId")
        val saved = if (remote.isNotBlank()) prefs(ctx).getString(workerKey(session, remote), null) else null
        if (!saved.isNullOrBlank()) {
            val linked = state.workers.singleOrNull { it.name == saved }
            if (linked != null) return linked
        }
        val accountId = row.optString("workerId")
        if (accountId.isNotBlank()) {
            val linkedNames = state.workers.filter {
                ctx.getSharedPreferences("team_apk_worker_links", Context.MODE_PRIVATE)
                    .getString(session.url + "|" + it.name, "") == accountId
            }
            if (linkedNames.size == 1) return linkedNames.first()
        }
        return state.workers.singleOrNull { it.name.trim().equals(row.optString("workerName").trim(), true) }
    }

    fun project(ctx: Context, session: TeamConnection, row: JSONObject, state: AppState): Project? {
        val remote = row.optString("projectId")
        val saved = if (remote.isNotBlank()) prefs(ctx).getString(projectKey(session, remote), null) else null
        if (!saved.isNullOrBlank()) {
            val linked = state.projects.singleOrNull { projectId(it) == saved }
            if (linked != null) return linked
        }
        if (remote.isNotBlank()) {
            val key = prefs(ctx).getString(projectKey(session, remote), "").orEmpty()
            val matches = state.projects.filter {
                key==TeamProjectKeys.legacy(it) || key==TeamProjectKeys.distinct(it)
            }
            val exact=matches.singleOrNull {
                it.code.trim().equals(row.optString("projectCode").trim(),true) &&
                it.name.trim().equals(row.optString("projectName").trim(),true)
            }
            if(exact!=null)return exact
            if(matches.size==1 && row.optString("projectName").isBlank())return matches.first()
            if(matches.isNotEmpty())return null
        }
        val code = row.optString("projectCode").trim()
        val name = row.optString("projectName").trim()
        if(code.isBlank())return null
        val candidates=state.projects.filter { it.code.trim().equals(code,true) }
        return if(name.isNotBlank())candidates.singleOrNull { it.name.trim().equals(name,true) }
            else candidates.singleOrNull()
    }

    fun remember(ctx: Context, session: TeamConnection, row: JSONObject, worker: Worker?, project: Project) {
        val edit = prefs(ctx).edit()
        row.optString("workerId").takeIf { it.isNotBlank() }?.let { id ->
            if (worker != null) edit.putString(workerKey(session, id), worker.name)
        }
        row.optString("projectId").takeIf { it.isNotBlank() }?.let { id ->
            edit.putString(projectKey(session, id), projectId(project))
        }
        edit.apply()
    }

    fun linkRemoteProject(ctx: Context, session: TeamConnection, remoteId: String, localKey: String, project: Project? = null) {
        prefs(ctx).edit().putString(projectKey(session, remoteId), project?.let(::projectId) ?: localKey).apply()
    }

    data class Summary(val added: Int, val alreadyStored: Int, val unmatched: Int, val warnings: List<String>)

    suspend fun reconcile(ctx: Context, session: TeamConnection, response: JSONObject): Summary =
        withContext(Dispatchers.IO) {
            val rows = response.optJSONArray("entries") ?: return@withContext Summary(0, 0, 0, emptyList())
            if(!TeamCorrectionSync.tryBeginTransfer(ctx))return@withContext Summary(0,0,0,emptyList())
            try{
            val api = TeamApi(session)
            val bindings=TeamCatalogSync.projectBindings(api)
            var added = 0
            var existing = 0
            var unmatched = 0
            val warnings = mutableListOf<String>()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.optString("status") != "approved"||row.optBoolean("automaticImport")) continue
                if(TeamLocalWorkAuthority.decided(ctx,"team:"+TeamApi.id(row.getString("id"))))continue
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                try {
                    val result=DataFiles.withLock{
                        check(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti."}
                        val binding=TeamAutomaticWork.resolve(ctx,session,row,Store.load(ctx),bindings)?:return@withLock null
                        TeamImport.work(ctx,row,binding.worker,binding.project,requireExistingMatches=true)
                    }
                    if(result==null){unmatched++;continue}
                    if (result.added) added++ else existing++
                    try { api.acknowledge(entryId = row.getString("id")) }
                    catch(e:kotlinx.coroutines.CancellationException){throw e}
                    catch (e: Exception) {
                        warnings.add("Sunucuya aktarım işareti iletilemedi: " + (e.message ?: "bağlantı hatası"))
                    }
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch (e: Exception) {
                    warnings.add(row.optString("workerName") + " " + row.optString("workDate") + ": " +
                        (e.message ?: "Aktarım tamamlanamadı"))
                }
            }
            Summary(added, existing, unmatched, warnings)
            }finally{TeamCorrectionSync.endTransfer()}
        }
}
