package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate

/** One person's card. All remote controls require the same verified immutable account link. */
@Composable
internal fun WorkerProfileCard(state:AppState,worker:Worker,onSave:(Worker)->Unit,onPay:()->Unit,
    onLink:()->Unit,onReminders:(String)->Unit){
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    val today=LocalDate.now()
    var reload by remember{mutableStateOf(0)}
    val session=remember(reload){TeamCredentials.load(ctx)}
    var users by remember(session,reload){mutableStateOf<List<JSONObject>?>(null)}
    var loading by remember(session,reload){mutableStateOf(session!=null)}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var sub by remember{mutableStateOf("")}
    var confirm by remember{mutableStateOf(false)}
    var email by remember(worker.profile){mutableStateOf(worker.profile.email)}
    var field by remember(worker.profile,worker.payTerms){mutableStateOf(worker.profile.fieldOverride?:WorkerPay.kind(worker,today).field)}
    val defaults=worker.workDefaults()
    var start by remember(worker.profile){mutableStateOf(hm(defaults[0]))}
    var pause by remember(worker.profile){mutableStateOf(hm(defaults[1]))}
    var end by remember(worker.profile){mutableStateOf(hm(defaults[2]))}
    LaunchedEffect(session,reload){
        if(session==null)return@LaunchedEffect
        try{
            val rows=TeamApi(session).json("/api/admin/users").getJSONArray("users")
            require(rows.length()<=1000)
            users=(0 until rows.length()).map{rows.getJSONObject(it)}
        }catch(e:CancellationException){throw e}
        catch(_:Exception){users=null;message="Web hesabı doğrulanamadı. Yerel kayıtlar korunuyor."}
        finally{loading=false}
    }
    val localId=session?.let{TeamWorkerLinks.confirmed(ctx,it.url,listOf(worker.name))[worker.name]}.orEmpty()
    val bound=users?.singleOrNull{it.optString("apkSourceWorker")==worker.name}
    // An existing exact server binding can be reselected via synchronization after restoring a phone.
    val account=bound?.takeIf{localId.isNotBlank()&&it.optString("id")==localId}
    val conflicting=localId.isNotBlank()&&account==null
    val needsBinding=bound!=null&&account==null
    val term=WorkerPay.at(worker,today)
    val status=if(worker.profile.active)"Aktif" else "Pasif"
    AdmSummaryBand(expandToContent=true){
        Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Icon(Icons.Default.PersonOutline,null,Modifier.size(35.dp),tint=MaterialTheme.colorScheme.inversePrimary)
            Column(Modifier.weight(1f)){
                Text(worker.name,style=MaterialTheme.typography.titleLarge,color=MaterialTheme.colorScheme.inverseOnSurface)
                Text(WorkerPay.kind(worker,today).label,color=MaterialTheme.colorScheme.inverseOnSurface)
            }
            Text(status,color=MaterialTheme.colorScheme.inversePrimary)
        }
    }
    if(message.isNotBlank())FinanceNotice(message)
    if(loading||busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    AdmCard{
        AdmSection("Kişisel bilgiler",Icons.Default.PersonOutline)
        AdmListRow(worker.name,"Geçmiş kayıtların değişmez çalışan adı",Icons.Default.Badge)
        AdmField("E-posta · yerel iletişim bilgisi",email,{email=it},icon=Icons.Default.Email,keyboardType=KeyboardType.Email)
        Row(verticalAlignment=Alignment.CenterVertically){
            Switch(field,{field=it},enabled=!busy)
            Spacer(Modifier.width(10.dp));Text("Saha çalışanı")
        }
        AdmListRow(account?.optString("phone")?.ifBlank{"Telefon yok"}?:"Telefon doğrulanmadı",
            account?.optString("preferredLanguage")?.uppercase()?:"Dil · web hesabından",Icons.Default.Phone)
        if(account!=null)AdmAction("Telefon ve dili düzenle",{sub="account"},icon=Icons.Default.Edit,primary=false,enabled=!busy)
    }
    AdmCard(padding=0.dp){
        AdmListRow("Ücret ve maliyet",term?.let{t->if(t.kind.hourly)money(t.hourlyRate)+"/sa" else if(t.salaryEnabled)money(t.monthly)+"/ay" else "Maaş kapalı"}?:money(worker.rate)+"/sa",
            Icons.Default.Payments,onClick=onPay)
        AdmDivider()
        AdmListRow("Web hesabı",when{account!=null->account.optString("username")+" · "+if(account.optBoolean("active"))"Etkin" else "Kapalı"
            needsBinding->"Mevcut sunucu hesabı · eşleştirme gerekli";conflicting->"Bağlantı doğrulanmadı";session==null->"Portal bağlı değil";else->"Hesap eşleştirilmedi"},
            Icons.Default.Language,onClick={if(!busy){if(account==null)onLink() else sub="account"}})
        if(account==null)Text("Hesap açma/eşleştirme ve senkronizasyon için web hesabı satırına dokunun.",style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(12.dp))
        AdmDivider()
        AdmListRow("Müşteri yetkileri","BE / NL ayrı · kesin hesap bağlantısı",Icons.Default.Business,onClick={if(!busy){if(account==null)onLink() else sub="customer"}})
        AdmDivider()
        AdmListRow("Timewax erişimi","Salt okunur · doğrulanmış kaynak",Icons.Default.CalendarToday,onClick={if(!busy){if(account==null)onLink() else sub="timewax"}})
        AdmDivider()
        AdmListRow("WhatsApp ve hatırlatmalar",if(account?.optBoolean("whatsappOptIn")==true)"İletişim izni mevcut" else "İzin yok / doğrulanmadı",Icons.Default.Chat,onClick={
            if(!busy){if(account==null)onLink() else sub="account"}
        })
        if(account!=null)AdmAction("Kişiye özel hatırlatma saatleri",{onReminders(account.getString("id"))},icon=Icons.Default.Schedule,primary=false,enabled=!busy,modifier=Modifier.padding(10.dp).fillMaxWidth())
    }
    AdmCard{
        AdmSection("Çalışma düzeni",Icons.Default.CalendarMonth)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            AdmField("Başlangıç",start,{start=it},Modifier.weight(1f),placeholder="07:00")
            AdmField("Mola",pause,{pause=it},Modifier.weight(1f),placeholder="00:45")
            AdmField("Bitiş",end,{end=it},Modifier.weight(1f),placeholder="15:45")
        }
        Text("Bu saatler yeni APK çalışmasının başlangıç değeridir; doğrulanmış hesaplarda başarılı tam eşitleme sonrası portalın yeni çalışma formuna da gelir. Eski çalışma ve WhatsApp hatırlatma saatleri değişmez.",style=MaterialTheme.typography.bodySmall)
        if(account!=null){
            val days=account.optJSONArray("workDays")
            val labels=listOf("Pzt","Sal","Çar","Per","Cum","Cmt","Paz")
            val selected=(0 until (days?.length()?:0)).mapNotNull{labels.getOrNull(days!!.optInt(it,-1))}
            AdmListRow("Normal çalışma günleri",selected.joinToString(" · ").ifBlank{"Seçili gün yok"},Icons.Default.DateRange,onClick={sub="account"})
        }
    }
    AdmAction("Değişiklikleri kaydet",{
        try{
            val profile=worker.profile.copy(email=email.trim(),fieldOverride=field.takeUnless{it==WorkerPay.kind(worker,today).field},
                start=TeamImport.minutes(start.trim()),pause=TeamImport.minutes(pause.trim()),end=TeamImport.minutes(end.trim()))
            onSave(worker.copy(profile=profile));message="Yerel çalışan bilgileri güncellendi."
        }catch(_:Exception){message="E-posta ve HH:mm biçimindeki çalışma saatlerini kontrol edin."}
    },icon=Icons.Default.Check,enabled=!busy)
    AdmAction(if(worker.profile.active)"Pasife al" else "Etkinleştir",{confirm=true},icon=Icons.Default.Inventory2,primary=false,enabled=!busy&&!loading)
    Text("Pasife alma yeni saha seçimlerini kapatır. Bağlı portal hesabı doğrulanırsa kapatılır. Maaş ödemesi bağımsızdır; geçmiş kayıtlar silinmez.",style=MaterialTheme.typography.bodySmall)
    if(session==null||users==null)Text("Portal durumu doğrulanamadı; bağlı bir hesap varsa ayrıca kapatılmalıdır.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
    AdmAction("Hesap durumunu yenile",{reload++},icon=Icons.Default.Refresh,primary=false,enabled=!busy&&!loading)
    if(confirm)AdmConfirm(if(worker.profile.active)"Çalışanı pasife al" else "Çalışanı etkinleştir",
        if(worker.profile.active)if(account!=null)"Bu kesin bağlı portal hesabı ve oturumları kapatılacak. Yeni saha seçimleri kapanır. Maaş planı ve geçmiş korunur." else
            "Yerel saha seçimi kapanacak. Portal hesabı doğrulanmadı; varsa ayrıca kapatın. Maaş planı ve geçmiş korunur."
        else "Yerel çalışan tekrar etkin olur. Portal erişimi otomatik açılmaz; ayrı onayla web hesabından açabilirsiniz.",
        if(worker.profile.active)"Pasife al" else "Etkinleştir",{
            confirm=false
            scope.launch{
                busy=true;message=""
                try{
                    if(worker.profile.active){
                        check(!conflicting&&!needsBinding){"Önce mevcut hesap bağlantısını doğrulayın."}
                        if(account!=null&&session!=null){
                            val result=TeamApi(session).json("/api/admin/apk-worker-deactivate","PUT",JSONObject().put("userId",account.getString("id")).put("name",worker.name))
                            require(result.getBoolean("ok")&&!result.getBoolean("active")&&result.getString("userId")==account.getString("id"))
                        }
                    }
                    onSave(worker.copy(profile=worker.profile.copy(active=!worker.profile.active)))
                    message=if(worker.profile.active&&account==null)"Yerel çalışan pasife alındı. Portal durumu ayrıca kontrol edilmeli." else "Çalışan durumu güncellendi."
                    reload++
                }catch(e:CancellationException){throw e}
                catch(e:Exception){message=e.message?:"Çalışan durumu doğrulanamadı."}
                finally{busy=false}
            }
        },{confirm=false},destructive=worker.profile.active)
    if(session!=null&&account!=null){
        val done:(String)->Unit={notice->sub="";message=notice;reload++}
        when(sub){
            "account"->TeamWorkerAccountEditor(session,account,users.orEmpty(),{sub=""},done,allowEnable=worker.profile.active)
            "customer"->TeamCustomerAccessEditor(session,account,{sub=""},done)
            "timewax"->TeamTimewaxAccessEditor(session,{sub=""},done,onlyUserId=account.getString("id"))
        }
    }
}
