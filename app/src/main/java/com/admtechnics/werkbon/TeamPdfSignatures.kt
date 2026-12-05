package com.admtechnics.werkbon

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import org.json.JSONObject

/** Only a verified server signature for exactly the selected local project/week may enter a PDF. */
internal object TeamPdfSignatures {
    private fun row(date: String, start: String, end: String, pause: Int) = "$date|$start|$end|$pause"

    suspend fun load(ctx: Context, state: AppState, session: TeamConnection, projectLabel: String,
                     entries: List<WorkEntry>, year: Int, week: Int): List<PdfMaker.PdfSignature> {
        val project = state.projects.singleOrNull { "${it.code} - ${it.name}" == projectLabel }
            ?: throw IllegalStateException("İmza için proje eşleşmesi bulunamadı.")
        val monday = mondayOf(year, week)
        val api = TeamApi(session)
        val projectKey = TeamProjectKeys.boundKey(project,TeamCatalogSync.projectBindings(api))
        val response = api.json("/api/admin/signatures/pdf?weekStart=$monday&projectKey=$projectKey")
        val rows = response.getJSONArray("signatures")
        val preferences = ctx.getSharedPreferences("team_apk_worker_links", Context.MODE_PRIVATE)
        val result = mutableListOf<PdfMaker.PdfSignature>()
        val used = mutableSetOf<String>()
        for (i in 0 until rows.length()) {
            val signature = rows.getJSONObject(i)
            val remote = signature.getString("workerId")
            val name = signature.getString("workerName")
            require(signature.getBoolean("valid")) { "$name: imza artık geçerli değil; yeniden imza alın." }
            val worker = state.workers.singleOrNull {
                preferences.getString(session.url + "|" + it.name, "") == remote
            } ?: throw IllegalStateException("$name: önce APK'daki çalışan hesabını eşleştirin.")
            require(used.add(worker.name)) { "Aynı çalışan için birden fazla imza bulundu." }
            val local = entries.filter { it.project == projectLabel && it.worker == worker.name }.map {
                row(monday.plusDays(it.day.toLong()).toString(), hm(it.start), hm(it.end), it.pause)
            }.sorted()
            val signed = signature.getJSONArray("workRows")
            val remoteRows = (0 until signed.length()).map {
                val r = signed.getJSONObject(it)
                row(r.getString("workDate"), r.getString("start"), r.getString("end"), r.getInt("breakMinutes"))
            }.sorted()
            require(local.isNotEmpty() && local == remoteRows) {
                "${worker.name}: telefondaki saatler imzalanan saatlerle aynı değil. Önce eşitleyin ve gerekirse yeniden imzalatın."
            }
            val png = Base64.decode(signature.getString("imageBase64"), Base64.DEFAULT)
            require(png.isNotEmpty() && png.size <= 1024 * 1024) { "İmza resmi geçersiz." }
            val sha = MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) }
            require(sha == signature.getString("sha256")) { "İmza bütünlüğü doğrulanamadı." }
            result.add(PdfMaker.PdfSignature(worker.name, signature.getString("signerName"), signature.getString("signedAt"), png))
        }
        return result
    }
}
