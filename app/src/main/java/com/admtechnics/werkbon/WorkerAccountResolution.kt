package com.admtechnics.werkbon

import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Explicit server link, not matching display names or unconfirmed local choices. */
internal object WorkerAccountResolution{
    private val usernameCharacters=Regex("[\\p{L}\\p{M}\\p{N} ._-]+")
    fun normalizeUsername(value:String):String =
        Normalizer.normalize(Normalizer.normalize(value.trim(),Normalizer.Form.NFC).replace('İ','i').lowercase(Locale.ROOT),Normalizer.Form.NFC)
    fun validUsername(value:String):Boolean {
        val login=normalizeUsername(value)
        return login.codePointCount(0,login.length) in 2..64&&login.matches(usernameCharacters)
    }
    fun validPassword(value:String):Boolean=value.codePointCount(0,value.length) in 8..256

    fun bound(name:String,confirmed:String,selected:String,users:List<JSONObject>):JSONObject?{
        val row=users.singleOrNull{it.optString("apkSourceWorker")==name}?:return null
        val id=row.optString("id")
        return row.takeIf{id.isNotBlank()&&(confirmed.isBlank()||confirmed==id)&&(selected.isBlank()||selected==id)&&users.count{it.optString("id")==id}==1}
    }
    fun loginCandidate(username:String,users:List<JSONObject>):JSONObject?{
        val login=normalizeUsername(username)
        if(login.isBlank())return null
        return users.singleOrNull{normalizeUsername(it.optString("username"))==login}
    }
    fun validateRecovery(worker:Worker,id:String,username:String,confirmed:Map<String,String>,selected:Map<String,String>,users:List<JSONObject>):JSONObject{
        require(worker.profile.active){"Önce eski çalışanı geri açın."}
        val account=loginCandidate(username,users)?.takeIf{it.optString("id")==id&&id.isNotBlank()&&it.optString("role")=="employee"&&users.count{u->u.optString("id")==id}==1}
            ?:error("Mevcut çalışan hesabı doğrulanamadı.")
        val source=account.optString("apkSourceWorker")
        require(source.isBlank()||source==worker.name){"Bu hesap başka bir çalışan kaydına bağlı. Eski çalışanı geri açın."}
        require(confirmed[worker.name].orEmpty() in listOf("",id)&&selected[worker.name].orEmpty() in listOf("",id)&&
            confirmed.none{(name,v)->name!=worker.name&&v==id}&&selected.none{(name,v)->name!=worker.name&&v==id}&&
            users.none{it.optString("apkSourceWorker")==worker.name&&it.optString("id")!=id}){"Hesap başka bir çalışanla eşleşmiş."}
        return account
    }
    fun validateChoice(worker:Worker,id:String,confirmed:Map<String,String>,selected:Map<String,String>,users:List<JSONObject>){
        require(id.isNotBlank()&&selected[worker.name]==id){"Önce bu kişinin web hesabını açıkça seçin."}
        require(confirmed[worker.name].orEmpty() in listOf("",id)&&confirmed.none{(name,v)->name!=worker.name&&v==id}&&selected.none{(name,v)->name!=worker.name&&v==id}){"Hesap başka bir çalışanla eşleşmiş."}
        val account=users.singleOrNull{it.optString("id")==id}?:error("Web hesabı bulunamadı.")
        val source=account.optString("apkSourceWorker")
        require(source.isBlank()||source==worker.name){"Web hesabı başka bir kişiye bağlı."}
        require(users.none{it.optString("apkSourceWorker")==worker.name&&it.optString("id")!=id}){"Bu kişinin zaten başka bir web hesabı var."}
        require(account.optBoolean("active")||source==worker.name){"Kapalı hesaba yeni bağlantı kurulamaz."}
    }
}
