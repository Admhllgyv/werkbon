package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal data class TeamCustomerGrant(val key:String,val kind:String,val label:String,
    val selected:Boolean,val activeCount:Int,val projectLabels:List<String>)
internal data class TeamCustomerAccessSnapshot(val revision:String,val groups:List<TeamCustomerGrant>,val unrestricted:Boolean=false) {
    val selectedKeys get()=groups.filter { it.selected }.map { it.key }.toSet()
    companion object {
        fun parse(json:JSONObject):TeamCustomerAccessSnapshot {
            val revision=json.getString("revision")
            require(revision.matches(Regex("[a-f0-9]{64}"))) { "Müşteri erişim sürümü geçersiz." }
            val array=json.getJSONArray("groups")
            require(array.length()<=10000)
            val groups=(0 until array.length()).map { i ->
                val row=array.getJSONObject(i)
                val kind=row.getString("kind")
                val key=row.getString("key")
                val label=row.getString("label")
                val count=row.getInt("activeCount")
                val selected=row.getBoolean("selected")
                require(kind in setOf("customer","project") && key.startsWith(kind+":") && key.length in 2..220 &&
                    label.isNotBlank() && count>=0 && (count>0||selected)) { "Müşteri erişim bilgisi geçersiz." }
                val labels=row.getJSONArray("projectLabels")
                TeamCustomerGrant(key,kind,label,selected,count,(0 until labels.length()).map { labels.getString(it) })
            }
            require(groups.map { it.key }.distinct().size==groups.size) { "Müşteri erişim listesinde tekrar var." }
            return TeamCustomerAccessSnapshot(revision,groups,json.optBoolean("unrestricted"))
        }
    }
}

@Composable
internal fun TeamCustomerAccessEditor(session:TeamConnection,user:JSONObject,onDismiss:()->Unit,onSaved:(String)->Unit) {
    val id=user.getString("id")
    val endpoint="/api/admin/users/"+TeamApi.id(id)+"/customer-access"
    val scope=rememberCoroutineScope()
    var snapshot by remember(id,session.url){mutableStateOf<TeamCustomerAccessSnapshot?>(null)}
    var selected by remember(id,session.url){mutableStateOf<Set<String>>(emptySet())}
    var query by remember(id){mutableStateOf("")}
    var reload by remember(id){mutableStateOf(0)}
    var busy by remember(id){mutableStateOf(true)}
    var error by remember(id){mutableStateOf("")}
    var confirmEmpty by remember(id){mutableStateOf(false)}
    LaunchedEffect(endpoint,session.url,reload){
        busy=true;error=""
        snapshot=null;selected=emptySet()
        try {
            val data=TeamCustomerAccessSnapshot.parse(TeamApi(session).json(endpoint))
            snapshot=data;selected=data.selectedKeys
        } catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message?:"Müşteri erişimleri alınamadı."}
        finally{busy=false}
    }
    fun save(){
        val original=snapshot?:return
        if(busy||selected==original.selectedKeys)return
        val keys=selected.sorted()
        scope.launch {
            busy=true;error=""
            try {
                val result=TeamCustomerAccessSnapshot.parse(TeamApi(session).json(endpoint,"PUT",
                    JSONObject().put("revision",original.revision).put("selectedKeys",JSONArray(keys))))
                snapshot=result;selected=result.selectedKeys
                onSaved("Müşteri erişimleri güncellendi. Geçmiş kayıtlar korundu.")
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"Atamalar kaydedilemedi."}
            finally{busy=false}
        }
    }
    AdmSheet("Müşteri ve proje erişimleri",{if(!busy)onDismiss()},user.optString("name")){
        AdmCard{
            AdmSection(if(user.optString("role")=="admin")"Yönetici erişimi" else "Çalışanın portalda göreceği firmalar",Icons.Default.Business)
            if(user.optString("role")=="admin")Text("Bu hesap tüm etkin müşterileri ve projeleri görür.") else {
            Text("Bir firma seçildiğinde ona bağlı mevcut ve yeni projeler görünür. Müşterisi olmayan projeler ayrı seçilir. BE ve NL firma kartları birbirinden bağımsızdır.",
                style=MaterialTheme.typography.bodySmall)
            Text("Erişimi kaldırmak geçmiş saatleri, fişleri ve imzaları silmez; yalnızca yeni çalışma ve gider girişini sınırlar.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank()){
            Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            AdmAction("Listeyi yeniden yükle (taslağı sıfırla)",{reload++},icon=Icons.Default.Refresh,primary=false,enabled=!busy)
        }
        snapshot?.let{data->
            AdmField("",""+query,{query=it},icon=Icons.Default.Search,placeholder="Firma, şehir veya proje ara")
            Text(if(data.unrestricted)"Yönetici · Tüm etkin projeler" else selected.size.toString()+" erişim seçili",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
            val visible=data.groups.filter{g->(g.label+" "+g.projectLabels.joinToString(" ")).contains(query,ignoreCase=true)}
            if(data.groups.isEmpty())AdmEmpty("Henüz atanacak proje yok","Önce APK proje kataloğunu siteye eşitleyin.",Icons.Default.FolderOpen)
            else if(visible.isEmpty())Text("Aramanıza uygun firma bulunamadı.",style=MaterialTheme.typography.bodySmall)
            else AdmCard(padding=0.dp){
                visible.forEachIndexed{index,g->
                    Row(Modifier.fillMaxWidth().toggleable(value=g.key in selected,enabled=!busy&&!data.unrestricted,role=Role.Checkbox,
                        onValueChange={checked->selected=if(checked)selected+g.key else selected-g.key}).padding(vertical=10.dp,horizontal=8.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Checkbox(checked=g.key in selected,onCheckedChange=null,enabled=!busy&&!data.unrestricted)
                        Column(Modifier.weight(1f).padding(end=8.dp)){
                            Text(g.label,style=MaterialTheme.typography.titleSmall)
                            Text(if(g.activeCount==0)"Etkin proje yok · mevcut erişim saklanıyor"
                                else if(g.kind=="customer")g.activeCount.toString()+" etkin proje"
                                else "Bağımsız proje",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            for(label in g.projectLabels)Text(label,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if(index<visible.lastIndex)AdmDivider()
                }
            }
            if(selected.isEmpty()&&!data.unrestricted)FinanceNotice("Hiçbir müşteri seçili değil. Çalışan yeni proje seçemez.",true)
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                AdmAction(if(data.unrestricted)"Kapat" else "Vazgeç",onDismiss,Modifier.weight(1f),primary=false,enabled=!busy)
                if(!data.unrestricted)AdmAction("Erişimleri kaydet",{if(selected.isEmpty())confirmEmpty=true else save()},Modifier.weight(1f),
                    Icons.Default.Check,enabled=!busy&&selected!=data.selectedKeys)
            }
        }
    }
    if(confirmEmpty)AdmConfirm("Tüm müşteri erişimleri kaldırılsın mı?",
        "Çalışan yeni proje seçemeyecek. Geçmiş kayıtları silinmeyecek.",
        "Erişimleri kaldır",{confirmEmpty=false;save()},{confirmEmpty=false},destructive=true)
}
