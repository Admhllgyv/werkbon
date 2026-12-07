package com.admtechnics.werkbon

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Deliberately separate from sandbox credentials and AppState/ZIP backup.
 * This connection stores credentials; the read-only API below never writes an invoice.
 * Creation is handled by the explicitly authorized journal/transport path.
 */
internal class BillitLiveConnection(val apiKey:String,val partyId:String) {
    init {
        require(apiKey.isNotBlank()&&apiKey.length<=4096&&apiKey.none{it.isISOControl()}) { "API anahtarı geçersiz." }
        require(partyId.matches(Regex("[1-9][0-9]{0,9}"))&&partyId.toLong()<=Int.MAX_VALUE) { "Party ID geçersiz." }
    }
}

internal object BillitLiveCredentials {
    private const val ALIAS="adm_billit_live_v1"
    private fun file(ctx:Context)=AtomicFile(File(ctx.noBackupFilesDir,"billit_live_v1.json"))
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun save(ctx:Context,c:BillitLiveConnection){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key())}
        val bytes=JSONObject().put("apiKey",c.apiKey).put("partyId",c.partyId).toString().toByteArray(Charsets.UTF_8)
        val data=JSONObject().put("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
            .put("ciphertext",Base64.encodeToString(cipher.doFinal(bytes),Base64.NO_WRAP)).toString().toByteArray(Charsets.UTF_8)
        val target=file(ctx);val output=target.startWrite()
        try{output.write(data);output.flush();output.fd.sync();target.finishWrite(output)}
        catch(e:Exception){target.failWrite(output);throw e}
    }
    fun load(ctx:Context):BillitLiveConnection? {
        val target=file(ctx)
        if(!target.baseFile.exists()&&!File(target.baseFile.path+".bak").exists())return null
        return try{
            val data=JSONObject(target.openRead().bufferedReader(Charsets.UTF_8).use{it.readText()})
            val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{
                init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(data.getString("iv"),Base64.NO_WRAP)))
            }
            val decoded=JSONObject(String(cipher.doFinal(Base64.decode(data.getString("ciphertext"),Base64.NO_WRAP)),Charsets.UTF_8))
            BillitLiveConnection(decoded.getString("apiKey"),decoded.getString("partyId"))
        }catch(_:Exception){error("Canlı Billit bağlantısı bu cihazda açılamadı. Bağlantıyı yeniden doğrulayın.")}
    }
    fun clear(ctx:Context){file(ctx).delete()}
}

internal data class BillitCompany(val partyId:String,val name:String,val vat:String)
internal data class BillitExistingOrder(val id:Long,val number:String,val reference:String,val sent:Boolean?)

internal object BillitLiveReadOnly {
    const val BASE="https://api.billit.be"
    internal fun vat(value:String,country:String="BE"):String {
        val clean=value.filter{it.isLetterOrDigit()}.uppercase(Locale.ROOT)
        return if(clean.firstOrNull()?.isDigit()==true)country.uppercase(Locale.ROOT)+clean else clean
    }
    internal fun company(body:JSONObject,partyId:String,expectedVat:String,country:String):BillitCompany {
        val all=body.getJSONArray("Companies")
        require(all.length()<=1000){"Billit firma listesi beklenen sınırı aştı."}
        val matches=(0 until all.length()).map{all.getJSONObject(it)}.filter{it.optString("PartyID")==partyId}
        val found=matches.singleOrNull()?:error("Party ID tek bir erişilebilir firmayla eşleşmedi.")
        require(found.getBoolean("APIAllowed")){"Bu firmada API erişimi açık değil."}
        val expected=vat(expectedVat,country)
        val actual=vat(found.getString("VATNumber"),country)
        require(expected.matches(Regex("[A-Z]{2}[A-Z0-9]{5,20}"))&&expected==actual){"Billit firması ile APK firma BTW numarası uyuşmuyor."}
        val name=found.getString("Name").trim()
        require(name.isNotEmpty()&&name.length<=300){"Billit firma adı geçersiz."}
        return BillitCompany(partyId,name,actual)
    }
    internal fun filterPath(property:String,value:String):String {
        require(property in setOf("OrderNumber","Reference","ExternalProviderID"))
        val clean=value.trim()
        require(clean.isNotEmpty()&&clean.length<=160&&clean.none{it.isISOControl()}){"Arama bilgisi geçersiz."}
        // OData string literal escaping, then encode the entire parameter.
        val filter="OrderType eq 'Invoice' and OrderDirection eq 'Income' and "+property+" eq '"+clean.replace("'","''")+"'"
        return "/v1/orders?"+URLEncoder.encode("\$filter","UTF-8")+"="+URLEncoder.encode(filter,"UTF-8")+"&"+URLEncoder.encode("\$top","UTF-8")+"=20"
    }
    internal fun orders(body:JSONObject,property:String,value:String):List<BillitExistingOrder>{
        val items=body.getJSONArray("Items")
        val next=body.keys().asSequence().filter{it.equals("NextPageLink",true)}.map{body.opt(it)}.toList()
        require(items.length()<=20&&next.all{it==null||it==JSONObject.NULL||it==""}){"Billit arama sonucu eksik; manuel kontrol gerekli."}
        return (0 until items.length()).map{i->
            val row=items.getJSONObject(i)
            val actual=row.getString(property)
            require(actual==value.trim()){"Billit arama yanıtı filtreyle eşleşmedi."}
            require(row.getString("OrderType")=="Invoice"&&row.getString("OrderDirection")=="Income"){"Billit belge tipi uyuşmuyor."}
            val id=row.getLong("OrderID");require(id>0)
            val sent=if(row.has("IsSent")&&!row.isNull("IsSent"))row.getBoolean("IsSent") else null
            BillitExistingOrder(id,row.getString("OrderNumber"),row.optString("Reference",""),sent)
        }.also{require(it.map{r->r.id}.distinct().size==it.size)}
    }
    internal fun get(c:BillitLiveConnection,path:String,environment:InvoiceEnvironment=InvoiceEnvironment.PRODUCTION):JSONObject {
        require(path=="/v1/account/accountInformation"||path.startsWith("/v1/orders?")||path.matches(Regex("/v1/orders/[1-9][0-9]{0,9}")))
        val host=when(environment){
            InvoiceEnvironment.PRODUCTION->BASE
            InvoiceEnvironment.SANDBOX->"https://api.sandbox.billit.be"
            else->error("Billit ortamı doğrulanamadı.")
        }
        val conn=URL(host+path).openConnection() as HttpURLConnection
        conn.requestMethod="GET";conn.instanceFollowRedirects=false
        conn.connectTimeout=15000;conn.readTimeout=30000
        conn.setRequestProperty("ApiKey",c.apiKey);conn.setRequestProperty("PartyID",c.partyId)
        conn.setRequestProperty("Accept","application/json")
        try{
            val status=conn.responseCode
            require(status in 200..299){"Billit salt okunur bağlantı başarısız (HTTP $status)."}
            val out=ByteArrayOutputStream()
            conn.inputStream.use{input->
                val chunk=ByteArray(8192)
                while(true){val n=input.read(chunk);if(n<0)break
                    require(out.size()+n<=2*1024*1024){"Billit yanıt boyutu sınırı aşıldı."}
                    out.write(chunk,0,n)
                }
            }
            return JSONObject(out.toString("UTF-8"))
        }finally{conn.disconnect()}
    }
    fun verify(c:BillitLiveConnection,state:AppState):BillitCompany=
        company(get(c,"/v1/account/accountInformation"),c.partyId,state.compBtw,state.compCountry)
    fun find(c:BillitLiveConnection,state:AppState,property:String,value:String):List<BillitExistingOrder>{
        verify(c,state)
        return orders(get(c,filterPath(property,value)),property,value)
    }
}
