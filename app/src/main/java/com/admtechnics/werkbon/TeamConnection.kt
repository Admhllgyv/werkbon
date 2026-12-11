package com.admtechnics.werkbon

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class TeamConnection(val url: String, val token: String, val name: String)

/** Device-bound token: encrypted at rest and deliberately outside all backup scopes. */
internal object TeamCredentials {
    private const val ALIAS = "adm_team_session_v1"
    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "team_session_v1.json")
    private fun portalAddress(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir, "team_portal_address"))
    fun lastUrl(ctx: Context): String = runCatching {
        TeamApi.normalizeUrl(portalAddress(ctx).openRead().bufferedReader().use { it.readText() })
    }.getOrDefault("")

    private fun rememberUrl(ctx: Context, url: String) {
        runCatching {
            val address = TeamApi.normalizeUrl(url)
            val target = portalAddress(ctx)
            val stream = target.startWrite()
            try { stream.write(address.toByteArray(Charsets.UTF_8)); target.finishWrite(stream) }
            catch (e: Exception) { target.failWrite(stream); throw e }
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }
    fun save(ctx: Context, value: TeamConnection) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = JSONObject().put("url", value.url).put("token", value.token).put("name", value.name).toString()
        val payload = JSONObject().put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("ciphertext", Base64.encodeToString(cipher.doFinal(data.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)).toString()
        val target = AtomicFile(file(ctx))
        val stream = target.startWrite()
        try { stream.write(payload.toByteArray()); target.finishWrite(stream) }
        catch (e: Exception) { target.failWrite(stream); throw e }
        rememberUrl(ctx, value.url)
    }
    fun load(ctx: Context): TeamConnection? {
        if (!file(ctx).exists()) return null
        return try {
            val payload = JSONObject(AtomicFile(file(ctx)).openRead().bufferedReader().use { it.readText() })
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(payload.getString("iv"), Base64.NO_WRAP)))
            }
            val raw = JSONObject(String(cipher.doFinal(Base64.decode(payload.getString("ciphertext"), Base64.NO_WRAP)), Charsets.UTF_8))
            TeamConnection(raw.getString("url"), raw.getString("token"), raw.getString("name"))
        } catch (_: Exception) { null } // A restored phone must sign in again; no fallback to plaintext.
    }
    fun clear(ctx: Context) {
        load(ctx)?.let { rememberUrl(ctx, it.url) }
        AtomicFile(file(ctx)).delete()
    }
}

internal class TeamApi(private val connection: TeamConnection) {
    /** Preserve status and the server detail; callers may distinguish a missing
     * route from a missing record or rejected write without parsing UI text. */
    class HttpFailure(val status:Int,val detail:String?,message:String):IllegalStateException(message)
    companion object {
        fun normalizeUrl(value: String): String {
            val uri = runCatching { URI(value.trim()) }.getOrNull()
                ?: throw IllegalArgumentException("Ekip adresi geçersiz.")
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null && uri.path.orEmpty() in listOf("", "/")) {
                "Ekip adresini https://ekip.firmaniz.be biçiminde girin."
            }
            require(uri.port == -1 || uri.port in 1..65535) { "Bağlantı adresinin portu geçersiz." }
            return value.trim().trimEnd('/')
        }
        fun id(value: String): String {
            require(Regex("[A-Za-z0-9_-]{1,120}").matches(value)) { "Kayıt kimliği geçersiz." }
            return value
        }
        suspend fun login(url: String, username: String, password: String): TeamConnection {
            val clean = normalizeUrl(url)
            val response = try {
                TeamApi(TeamConnection(clean, "", "")).json("/api/login", "POST",
                    JSONObject().put("username", username.trim()).put("password", password))
            } catch (e: HttpFailure) {
                if (e.status == 401) throw HttpFailure(401, null, "Yönetici kullanıcı adı veya şifre kabul edilmedi.")
                throw e
            }
            val user = response.getJSONObject("user")
            require(user.getString("role") == "admin") { "APK bağlantısı için yönetici hesabıyla giriş yapın." }
            return TeamConnection(clean, response.getString("token"), user.getString("name"))
        }
    }
    private suspend fun bytes(path: String, method: String = "GET", body: JSONObject? = null, limit: Int = 8 * 1024 * 1024): ByteArray = withContext(Dispatchers.IO) {
        require(path.startsWith("/api/"))
        val conn = URI(normalizeUrl(connection.url) + path).toURL().openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000; conn.readTimeout = 40_000
        conn.instanceFollowRedirects = false
        conn.requestMethod = method
        conn.setRequestProperty("Accept", "application/json, image/*")
        conn.setRequestProperty("X-Requested-With", "ADM-Werkbon")
        if (connection.token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${connection.token}")
        try {
            if (body != null) {
                conn.doOutput = true; conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val out = ByteArrayOutputStream()
            stream?.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val count = input.read(chunk); if (count < 0) break
                    check(out.size() + count <= limit) { "Sunucu yanıtı boyut sınırını aştı." }
                    out.write(chunk, 0, count)
                }
            }
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(out.toString("UTF-8")).opt("detail") as? String }.getOrNull()
                throw HttpFailure(status,detail,detail ?: when (status) {
                    401 -> "Ekip oturumu sona erdi. Yeniden giriş yapın."
                    403 -> "Bu işlem için yönetici yetkisi gerekiyor."
                    409 -> "Kayıt değişmiş; listeyi yenileyin."
                    in 300..399 -> "Ekip adresi başka adrese yönleniyor. Doğrudan HTTPS adresini kullanın."
                    else -> "Ekip sunucusuna ulaşılamadı (HTTP $status)."
                })
            }
            out.toByteArray()
        } finally { conn.disconnect() }
    }
    suspend fun json(path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        val content = bytes(path, method, body)
        return if (content.isEmpty()) JSONObject() else JSONObject(String(content, Charsets.UTF_8))
    }
    suspend fun bestellingPdf(customerNames:JSONArray,messageId:String,partId:String):ByteArray =
        bytes("/api/admin/bestelling-mail/pdf","POST",JSONObject()
            .put("customerNames",customerNames).put("messageId",id(messageId)).put("partId",partId),3*1024*1024)
    suspend fun image(receiptId: String): ByteArray = bytes("/api/receipts/${id(receiptId)}/image")
    suspend fun signatureImage(signatureId: String): ByteArray = bytes("/api/admin/period-signatures/${id(signatureId)}/image",limit=150000)
    suspend fun acknowledge(entryId: String? = null, receiptId: String? = null) = json("/api/admin/import-ack", "POST", JSONObject()
        .put("entryIds", JSONArray().also { if (entryId != null) it.put(id(entryId)) })
        .put("receiptIds", JSONArray().also { if (receiptId != null) it.put(id(receiptId)) }))
}
