package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Explicit manager selection, with no automatic assignment even for a unique match. */
@Composable
internal fun TeamWhatsAppProjectReview(session:TeamConnection,row:JSONObject,onDismiss:()->Unit,onDone:(String)->Unit) {
    val scope=rememberCoroutineScope()
    val id=TeamApi.id(row.getString("id"))
    val status=row.getString("status")
    val canMap=status=="submitted"&&!row.isNull("end")
    var projects by remember(id){mutableStateOf<List<JSONObject>>(emptyList())}
    var search by remember(id){mutableStateOf("")}
    var selected by remember(id){mutableStateOf("")}
    var error by remember(id){mutableStateOf("")}
    var busy by remember(id){mutableStateOf(false)}
    var loading by remember(id){mutableStateOf(false)}
    var refresh by remember(id){mutableStateOf(0)}
    var cancelling by remember(id){mutableStateOf(false)}
    var reason by remember(id){mutableStateOf("")}
    LaunchedEffect(session,id,refresh) {
        if(canMap){
            loading=true;error=""
            try{
                val array=TeamApi(session).json("/api/admin/entry-review-projects").getJSONArray("projects")
                projects=(0 until array.length()).map{array.getJSONObject(it)}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){projects=emptyList();error=e.message?:"Proje listesi alınamadı."}
            finally{loading=false}
        }
    }
    fun label(p:JSONObject)=listOf(p.optString("city"),p.optString("code"),p.optString("name"),p.optString("customerName")).filter{it.isNotBlank()}.joinToString(" · ")
    fun perform(block:suspend ()->Unit){
        scope.launch{
            if(busy)return@launch
            busy=true;error=""
            try{block()}catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"İşlem tamamlanamadı."}
            finally{busy=false}
        }
    }
    AdmSheet("WhatsApp proje eşleştirme",{if(!busy)onDismiss()},row.optString("workerName")+" · "+row.optString("workDate")){
        AdmCard{
            AdmListRow(row.getString("city"),row.getString("company"),Icons.Default.Business)
            if(row.optString("projectHint").isNotBlank())Text("Çalışanın proje bilgisi: "+row.optString("projectHint"),style=MaterialTheme.typography.bodySmall)
            Text(row.optString("start")+"–"+(if(row.isNull("end"))"…" else row.optString("end"))+" · "+row.optInt("breakMinutes")+" dk mola")
            Text(when(status){"open"->"Çalışanın bitiş bildirimi bekleniyor.";"cancelled"->"İptal edildi · "+row.optString("decisionNote");else->"Doğru projeyi seçin. Kesin eşleşmeden sonra saatler otomatik aktarım için kontrol edilir."},style=MaterialTheme.typography.bodySmall)
        }
        if(canMap&&!cancelling){
            AdmField("Proje ara",search,{search=it},icon=Icons.Default.Search,placeholder="Şehir, firma, kod veya proje adı")
            val terms=search.trim().split(Regex("\\s+")).filter{it.isNotBlank()}
            val filtered=projects.filter{p->terms.all{label(p).contains(it,true)}}
            val chosen=projects.singleOrNull{it.optString("id")==selected}
            if(chosen!=null)AdmCard{
                Text("Seçilen proje",style=MaterialTheme.typography.labelMedium)
                Text(label(chosen),style=MaterialTheme.typography.titleSmall)
            }
            AdmCard{
                if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
                else if(filtered.isEmpty())Text("Eşleşen proje yok. Aramayı değiştirin veya projeleri eşitleyin.")
                else filtered.take(60).forEach { p ->
                    val projectId=TeamApi.id(p.getString("id"))
                    AdmListRow(p.optString("city")+" · "+p.optString("code"),p.optString("name")+" · "+p.optString("customerName"),Icons.Default.FolderOpen,
                        trailing={RadioButton(selected=selected==projectId,onClick={if(!busy)selected=projectId},enabled=!busy)},
                        onClick={if(!busy)selected=projectId})
                }
                if(filtered.size>60)Text("İlk 60 proje gösteriliyor; aramayı daraltın.",style=MaterialTheme.typography.bodySmall)
            }
            AdmAction("Projeleri yenile",{selected="";refresh++},icon=Icons.Default.Refresh,primary=false,enabled=!busy&&!loading)
            AdmAction("Projeyi eşleştir",{
                perform{
                    require(chosen!=null){"Proje seçin."}
                    TeamApi(session).json("/api/admin/whatsapp-work/$id/map","POST",JSONObject().put("revision",row.getInt("revision")).put("projectId",selected))
                    onDone("Proje eşleştirildi. Saatler otomatik aktarım için kontrol edilecek.")
                }
            },icon=Icons.Default.Check,enabled=chosen!=null&&!busy&&!loading)
        }
        if(status!="cancelled"){
            if(!cancelling)AdmAction("Kaydı iptal et",{cancelling=true},icon=Icons.Default.Close,primary=false,enabled=!busy)
            else{
                AdmField("İptal nedeni",reason,{reason=it},multiline=true)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    AdmAction("Vazgeç",{cancelling=false;reason=""},Modifier.weight(1f),primary=false,enabled=!busy)
                    AdmAction("İptali onayla",{
                        perform{
                            require(reason.trim().length in 1..500){"İptal nedeni 1–500 karakter olmalı."}
                            TeamApi(session).json("/api/admin/whatsapp-work/$id/cancel","POST",JSONObject().put("revision",row.getInt("revision")).put("reason",reason.trim()))
                            onDone("WhatsApp kaydı iptal edildi. Geçmiş korundu.")
                        }
                    },Modifier.weight(1f),Icons.Default.Check,enabled=reason.isNotBlank()&&!busy)
                }
            }
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
