package com.admtechnics.werkbon

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.time.LocalDate
import org.json.JSONObject

/** A signature can enter a PDF only after verifying the entire original period against the local ledger. */
internal object TeamPdfSignatures {
    data class Bundle(val signatures: List<PdfMaker.PdfSignature>, val excluded: Int)
    suspend fun load(ctx: Context, state: AppState, session: TeamConnection, projectLabel: String,
                     weeks: Map<String,List<WorkEntry>>, year: Int, week: Int): Bundle {
        val project = state.projects.singleOrNull { TeamProjectKeys.label(it) == projectLabel }
            ?: throw IllegalStateException("İmza için proje eşleşmesi bulunamadı.")
        val monday = mondayOf(year, week)
        val api = TeamApi(session)
        val projectWeeks=weeks.mapValues{(_,rows)->rows.filter{resolveProject(state,it.project)==project}
            .map{it.copy(project=projectLabel)}}
        val bindings=TeamCatalogSync.projectBindings(api)
        val projectKey = TeamProjectKeys.boundKey(project,bindings)
        val projectId=bindings.single { it.key==projectKey }.projectId
        val response = api.json("/api/admin/signatures/pdf-v2?weekStart=$monday&projectKey=$projectKey")
        require(response.getString("projectId")==projectId&&response.getString("weekStart")==monday.toString()) { "İmza paketi farklı proje veya haftaya ait." }
        val rows = response.getJSONArray("signatures")
        require(rows.length()<=40) { "Çok fazla imza." }
        val preferences = ctx.getSharedPreferences("team_apk_worker_links", Context.MODE_PRIVATE)
        val result = mutableListOf<PdfMaker.PdfSignature>()
        val ids = mutableSetOf<String>()
        var excluded=0
        for (i in 0 until rows.length()) {
            val signature = rows.getJSONObject(i)
            val id=TeamApi.id(signature.getString("id"))
            require(ids.add(id)&&signature.getString("projectId")==projectId) { "İmza kimliği tekrarlı veya yanlış projeye ait." }
            if(!signature.getBoolean("valid")){excluded++;continue}
            // A stale local account mapping must not label a signature as another worker's.
            val remote=signature.getString("workerId")
            val worker=state.workers.singleOrNull {
                preferences.getString(session.url+"|"+it.name,"")==remote&&
                    it.name==signature.optString("linkedWorker")
            }
            if(worker==null){excluded++;continue}
            val start=LocalDate.parse(signature.getString("startDate"))
            val end=LocalDate.parse(signature.getString("endDate"))
            val signed=TeamSignatureCoverage.parseRows(signature,start,end)
            if(signed.none { it.date>=monday&&it.date<=monday.plusDays(6) }){excluded++;continue}
            if(!TeamSignatureCoverage.verifyRange(projectWeeks,projectLabel,worker.name,start,end,signed)){excluded++;continue}
            val png=Base64.decode(signature.getString("imageBase64"),Base64.DEFAULT)
            require(png.isNotEmpty()&&png.size<=150000) { "İmza resmi geçersiz." }
            val sha=MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) }
            require(sha==signature.getString("sha256")) { "İmza bütünlüğü doğrulanamadı." }
            val kind=signature.getString("kind")
            require(kind in setOf("period","legacy-week")) { "İmza türü bilinmiyor." }
            if(kind=="legacy-week") require(start==monday&&end==monday.plusDays(6)) { "Haftalık imza dönemi geçersiz." }
            result.add(PdfMaker.PdfSignature(id,worker.name,signature.getString("workerName"),
                listOf(signature.getString("projectCity"),signature.getString("projectCode"),signature.getString("projectName")).filter { it.isNotBlank() }.joinToString(" · "),
                signature.getString("signerName"),signature.getString("signedAt"),start,end,signed,png,kind=="legacy-week"))
        }
        return Bundle(result,excluded)
    }
}
