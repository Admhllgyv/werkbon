package com.admtechnics.werkbon

import org.json.JSONObject
import java.time.LocalDate

/** Local staff lifecycle is separate from dated remuneration and the remote login.
 * Old rows remain associated with the same stable legacy worker name.
 * Null field/schedule overrides retain legacy behavior.
 */
data class WorkerProfile(
    val active:Boolean=true,val fieldOverride:Boolean?=null,val email:String="",
    val start:Int?=null,val pause:Int?=null,val end:Int?=null,val phone:String="",
    // null: no explicit retirement; empty: retired without a configured portal.
    val portalRetirement:String?=null,
    // A genuinely new owner replacing a historical owner cannot inherit pre-start salary days.
    val ownerPayStartsHere:Boolean=false
){
    init{
        require(email.length<=254&&email.none{it.isISOControl()}&&
            (email.isBlank()||email.matches(Regex("[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]+"))))
        require(if(start==null||pause==null||end==null)start==null&&pause==null&&end==null
            else start in 0..1439&&end in 0..1439&&pause in 0..720&&end>start+pause)
        require(phone.isBlank()||phone.matches(Regex("\\+[1-9]\\d{7,14}")))
    }
    fun json()=JSONObject().put("active",active).put("fieldOverride",fieldOverride?:JSONObject.NULL).put("email",email)
        .put("start",start?:JSONObject.NULL).put("pause",pause?:JSONObject.NULL).put("end",end?:JSONObject.NULL).put("phone",phone)
        .put("portalRetirement",portalRetirement?:JSONObject.NULL).put("ownerPayStartsHere",ownerPayStartsHere)
    companion object{
        fun parse(j:JSONObject?):WorkerProfile{
            if(j==null)return WorkerProfile()
            fun minute(key:String)=if(j.isNull(key))null else j.getInt(key)
            return WorkerProfile(if(j.has("active"))j.getBoolean("active") else true,
                if(j.isNull("fieldOverride"))null else j.getBoolean("fieldOverride"),j.optString("email",""),
                minute("start"),minute("pause"),minute("end"),j.optString("phone",""),
                j.optString("portalRetirement").takeUnless{j.isNull("portalRetirement")},j.optBoolean("ownerPayStartsHere",false))
        }
    }
}
internal fun workerPhone(text:String,country:String=""):String {
    val clean=text.trim().filterNot{it.isWhitespace()||it in "()-."}
    val prefix=when(country.trim().uppercase(java.util.Locale.ROOT)) {
        "BE", "BELGIË", "BELGIQUE", "BELGIUM" -> "+32"
        "NL", "NEDERLAND", "NETHERLANDS" -> "+31"
        else -> ""
    }
    val international=when {
        clean.startsWith("00") -> "+"+clean.drop(2)
        clean.startsWith("0")&&prefix.isNotBlank() -> prefix+clean.drop(1)
        else -> clean
    }
    require(international.isBlank()||international.matches(Regex("\\+[1-9]\\d{7,14}"))){"Telefonu ülke koduyla girin. Örnek: +32 veya +31."}
    return international
}
internal fun Worker.isField(date:LocalDate)=profile.active&&(profile.fieldOverride?:WorkerPay.kind(this,date).field)
internal fun Worker.workDefaults():List<Int> =
    if(profile.start!=null&&profile.pause!=null&&profile.end!=null)listOf(profile.start,profile.pause,profile.end)
    else defaultTimes(name)
internal fun AppState.workDefaults(name:String):List<Int> =
    workers.singleOrNull{it.name==name}?.workDefaults()?:defaultTimes(name)
