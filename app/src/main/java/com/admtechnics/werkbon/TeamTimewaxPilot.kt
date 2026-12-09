package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.IsoFields

/** A temporary reviewed import for one authorized account, not live synchronization. */
internal data class TimewaxPilotRow(val date:LocalDate,val code:String,val title:String){
    val key get()=date.toString()+"|"+code
    fun json()=JSONObject().put("date",date.toString()).put("code",code).put("title",title)
    fun line()="$date | $code | $title"
    companion object{
        fun parseText(text:String,first:LocalDate):List<TimewaxPilotRow>{
            require(text.length<=30_000){"Plan metni çok büyük."}
            require(first.dayOfWeek.value==1)
            val lines=text.lineSequence().filter{it.isNotBlank()}.toList()
            require(lines.size in 1..100){"Boş okuma kabul edilmez; en fazla 100 plan satırı."}
            val byKey=linkedMapOf<String,TimewaxPilotRow>()
            for((index,line) in lines.withIndex()){
                val parts=line.split('|',limit=3).map{it.trim()}
                require(parts.size==3){"${index+1}. satır: tarih | proje kodu | proje adı"}
                val date=runCatching{LocalDate.parse(parts[0])}.getOrNull()
                require(date!=null&&date.toString()==parts[0]&&date>=first&&date<=first.plusDays(6)&&
                    date.year in 2000..2100){"${index+1}. satır: tarih seçilen haftada değil."}
                val code=parts[1];val title=parts[2]
                require(code.matches(Regex("[A-Z][0-9]{6}"))&&title.isNotBlank()&&title.length<=160&&title.none{it.isISOControl()}&&'|' !in title){"${index+1}. satır: proje bilgisi geçersiz."}
                val row=TimewaxPilotRow(date,code,title)
                require(byKey[row.key]?.let{it==row}!=false){"Aynı tarih ve proje için farklı ad var."}
                byKey[row.key]=row
            }
            return byKey.values.sortedWith(compareBy({it.date},{it.code}))
        }
    }
}
internal data class TimewaxPilotSnapshot(val revision:Int,val rows:List<TimewaxPilotRow>){
    companion object{
        fun parse(json:JSONObject,worker:String,first:LocalDate):TimewaxPilotSnapshot{
            require(json.getString("workerId")==worker&&json.getString("weekStart")==first.toString())
            val revision=json.getInt("revision");require(revision>=0)
            val rows=json.getJSONArray("rows")
            if(revision==0){require(rows.length()==0);return TimewaxPilotSnapshot(0,emptyList())}
            val text=(0 until rows.length()).joinToString("\n"){
                val row=rows.getJSONObject(it)
                row.getString("date")+" | "+row.getString("code")+" | "+row.getString("title")
            }
            val decoded=TimewaxPilotRow.parseText(text,first)
            require(decoded.size==rows.length())
            return TimewaxPilotSnapshot(revision,decoded)
        }
    }
}
@Composable
internal fun TeamTimewaxPilotSheet(session:TeamConnection,accounts:List<TimewaxAccount>,onDismiss:()->Unit,onSaved:()->Unit){
    require(accounts.isNotEmpty()&&accounts.all{it.available})
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    var worker by remember(session,accounts){mutableStateOf(accounts.first().id)}
    val labels=accounts.map{a->if(accounts.count{it.name==a.name}>1)a.name+" · "+a.id.takeLast(6) else a.name}
    val account=accounts.single{it.id==worker}
    val now=LocalDate.now()
    var year by remember{mutableStateOf(now.get(IsoFields.WEEK_BASED_YEAR))}
    var week by remember{mutableStateOf(now.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))}
    val first=mondayOf(year,week)
    val api=remember(session){TeamApi(session)}
    val path="/api/admin/timewax-pilot/"+TeamApi.id(worker)
    var reload by remember{mutableStateOf(0)}
    var snapshot by remember(session,worker,first,reload){mutableStateOf<TimewaxPilotSnapshot?>(null)}
    var input by remember(session,worker,first,reload){mutableStateOf("")}
    var loading by remember(session,worker,first,reload){mutableStateOf(true)}
    var error by remember(session,worker,first,reload){mutableStateOf("")}
    var saving by remember{mutableStateOf(false)}
    var confirm by remember(session,worker,first,reload){mutableStateOf(false)}
    fun current(){check(TeamCredentials.load(ctx)==session){"Ekip bağlantısı değişti."}}
    LaunchedEffect(session,worker,first,reload){
        try{
            current()
            val data=TimewaxPilotSnapshot.parse(api.json(path+"?weekStart=$first"),worker,first)
            current();snapshot=data;input=data.rows.joinToString("\n"){it.line()}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message?:"Pilot planı alınamadı."}
        finally{loading=false}
    }
    val parsed=remember(input,first){runCatching{TimewaxPilotRow.parseText(input,first)}}
    val rows=parsed.getOrNull()
    val old=snapshot
    val removed=if(old!=null&&rows!=null)old.rows.count{prior->rows.none{it.key==prior.key}} else 0
    AdmSheet("Timewax plan pilotu",{if(!saving)onDismiss()},"Yalnız yönetici tarafından incelenmiş tarih ve proje"){
        FinanceNotice("Canlı eşitleme değildir. Yalnız yetkili ADM çalışanının tam kontrol edilen haftasını aktarın. Başka kişilerin verilerini, şifreyi veya saat bilgisini eklemeyin.")
        if(!saving&&!confirm){
            Picker("Çalışan",labels[accounts.indexOf(account)],labels,{label->worker=accounts[labels.indexOf(label)].id})
            AdmWeekPicker(year,week){y,w->year=y;week=w}
        }else Text(account.name+" · "+first)
        if(loading||saving)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank()){
            FinanceNotice(error,true)
            AdmAction("Güncel haftayı yeniden aç",{reload++},primary=false,enabled=!loading&&!saving)
        }
        if(old!=null){
            Text("Kayıt revizyonu: ${old.revision} · ${old.rows.size} plan",style=MaterialTheme.typography.bodySmall)
            Text("Her satır: YYYY-MM-DD | E123456 | Proje adı",style=MaterialTheme.typography.bodySmall)
            if(!saving&&!confirm)AdmField("İncelenmiş plan satırları",input,{if(it.length<=30_000)input=it},multiline=true)
            else Text(input,style=MaterialTheme.typography.bodySmall)
            if(input.isNotBlank()&&rows==null)Text(parsed.exceptionOrNull()?.message.orEmpty(),color=MaterialTheme.colorScheme.error)
            if(rows!=null){
                Text("${rows.size} benzersiz plan · ${removed} kaldırılan eski plan",style=MaterialTheme.typography.titleSmall)
                if(removed>0)FinanceNotice("Eski planlar yeni revizyonun dışında kalacak; geçmiş silinmeyecek. Eksik okuma yaptıysanız kaydetmeyin.",true)
            }
            AdmAction("Önizle ve onayla",{confirm=true},icon=Icons.Default.Check,
                enabled=!loading&&!saving&&!confirm&&rows!=null&&rows!=old.rows)
        }
    }
    if(confirm&&rows!=null&&old!=null)AlertDialog(onDismissRequest={confirm=false},
        title={Text("İncelenmiş haftayı aktar")},
        text={Text(account.name+" · "+first+" – "+first.plusDays(6)+"\n${rows.size} plan, ${removed} kaldırılan eski plan.\n\nYalnız izinli ADM kaynağının tam haftasını kontrol ettiğinizi onaylıyor musunuz? Saat, maaş, fatura veya Werkbon kaydı oluşturulmaz.")},
        confirmButton={TextButton(onClick={
            confirm=false;saving=true;error=""
            scope.launch{
                try{
                    current()
                    val payload=JSONObject().put("weekStart",first.toString()).put("expectedRevision",old.revision)
                        .put("expectedRemoved",removed).put("reviewed",true).put("rows",JSONArray(rows.map{it.json()}))
                    val saved=TimewaxPilotSnapshot.parse(api.json(path,"PUT",payload),worker,first)
                    current()
                    val stored=TimewaxPilotSnapshot.parse(api.json(path+"?weekStart=$first"),worker,first)
                    check(saved==stored&&stored.rows==rows&&stored.revision==old.revision+1){"Kaydedilen pilot planı doğrulanamadı."}
                    current();onSaved()
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.message?:"Pilot kaydı tamamlanamadı."}
                finally{saving=false}
            }
        }){Text("Onayla ve kaydet")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Vazgeç")}})
}
