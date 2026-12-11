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
    onLink:()->Unit,onReminders:(String)->Unit,onRestoreArchived:(Worker)->Unit={}){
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
    var phone by remember(worker.profile){mutableStateOf(worker.profile.phone)}
    var username by remember(worker.name){mutableStateOf("")}
    var password by remember(worker.name){mutableStateOf("")}
    var newAdmin by remember(worker.name){mutableStateOf(false)}
    var recoverConfirm by remember{mutableStateOf<JSONObject?>(null)}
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
            val verified=(0 until rows.length()).map{rows.getJSONObject(it)}
            TeamWorkerLinks.reconcileVerified(ctx,session.url,state.workers.map{it.name},verified)
            users=verified
        }catch(e:CancellationException){throw e}
        catch(_:Exception){users=null;message="Web hesabı doğrulanamadı. Yerel kayıtlar korunuyor."}
        finally{loading=false}
    }
    val localId=session?.let{TeamWorkerLinks.confirmed(ctx,it.url,listOf(worker.name))[worker.name]}.orEmpty()
    val selectedId=session?.let{TeamWorkerLinks.selection(ctx,it.url,listOf(worker.name))[worker.name]}.orEmpty()
    val bound=users?.singleOrNull{it.optString("apkSourceWorker")==worker.name}
    val account=users?.let{WorkerAccountResolution.bound(worker.name,localId,selectedId,it)}
    val conflicting=(localId.isNotBlank()||selectedId.isNotBlank()&&bound!=null)&&account==null
    val needsBinding=bound!=null&&account==null
    val selectedAccount=users?.singleOrNull{it.optString("id")==selectedId}
    var confirmLink by remember{mutableStateOf(false)}
    val canLink=worker.profile.active&&users?.let{rows->
        val names=state.workers.map{it.name}
        session!=null&&runCatching{WorkerAccountResolution.validateChoice(worker,selectedId,
            TeamWorkerLinks.confirmed(ctx,session.url,names),TeamWorkerLinks.selection(ctx,session.url,names),rows)}.isSuccess
    }==true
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
        LaunchedEffect(account?.optString("phone")) {
            if(phone.isBlank()&&worker.profile.phone.isBlank())phone=account?.optString("phone").orEmpty()
        }
        AdmField("Telefon",phone,{phone=it},icon=Icons.Default.Phone,keyboardType=KeyboardType.Phone,placeholder="+32… / +31…")
    }
    AdmCard(padding=0.dp){
        AdmListRow("Ücret ve maliyet","Bugün: "+(term?.let(::payTermLabel)?:money(worker.rate)+"/sa"),
            Icons.Default.Payments,onClick=onPay)
        AdmDivider()
        AdmListRow("Web hesabı",when{account!=null->account.optString("username")+" · "+if(account.optBoolean("active"))"Etkin" else "Kapalı"
            needsBinding->"Mevcut sunucu hesabı · eşleştirme gerekli";conflicting->"Bağlantı doğrulanmadı";session==null->"Portal bağlı değil";else->"Henüz portal hesabı yok"},
            Icons.Default.Language,onClick={if(!busy)sub="account"})
        if(account==null)Text("Bu karttan çalışan için kullanıcı adı ve şifre oluşturabilirsiniz.",style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(12.dp))
        AdmDivider()
        AdmListRow("Müşteri yetkileri","BE / NL ayrı · kesin hesap bağlantısı",Icons.Default.Business,onClick={if(!busy)sub="customer"})
        AdmDivider()
        AdmListRow("Timewax erişimi","Salt okunur · doğrulanmış kaynak",Icons.Default.CalendarToday,onClick={if(!busy)sub="timewax"})
        AdmDivider()
        AdmListRow("WhatsApp ve hatırlatmalar",if(account?.optBoolean("whatsappOptIn")==true)"İletişim izni mevcut" else "İzin yok / doğrulanmadı",Icons.Default.Chat,onClick={
            if(!busy)sub="whatsapp"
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
    AdmAction("Kişisel bilgileri kaydet",{
        try{
            val profile=worker.profile.copy(email=email.trim(),phone=workerPhone(phone,state.compCountry),fieldOverride=field.takeUnless{it==WorkerPay.kind(worker,today).field},
                start=TeamImport.minutes(start.trim()),pause=TeamImport.minutes(pause.trim()),end=TeamImport.minutes(end.trim()))
            onSave(worker.copy(profile=profile));message="Yerel çalışan bilgileri güncellendi."
            if(session!=null&&account!=null&&profile.phone!=account.optString("phone"))scope.launch{
                busy=true
                try {
                    TeamApi(session).json("/api/admin/users/"+TeamApi.id(account.getString("id")),"PUT",JSONObject().put("phone",profile.phone))
                    reload++
                }catch(e:CancellationException){throw e}
                catch(e:Exception){message="Telefon APK’ya kaydedildi. Portal güncellemesi bekliyor. Bağlantı geldiğinde tekrar kaydedin."}
                finally{busy=false}
            }
        }catch(e:Exception){message=e.message?:"E-posta, telefon ve çalışma saatlerini kontrol edin."}
    },icon=Icons.Default.Check,enabled=!busy)
    if(worker.profile.active)AdmAction("Çalışanı sil",{confirm=true},icon=Icons.Default.DeleteOutline,primary=false,enabled=!busy)
    AdmAction("Hesap durumunu yenile",{reload++},icon=Icons.Default.Refresh,primary=false,enabled=!busy&&!loading)
    if(confirm)AdmConfirm("Çalışanı sil",
        "Çalışan hemen APK'nın güncel listesinden çıkarılır. Geçmişi korunur. Varsa bağlı web hesabı, bağlantı kurulduğunda kapatılır; o zamana kadar portal erişimi kapatılmış sayılmaz.",
        "Sil",{
            confirm=false
            onSave(TeamStaffRoster.retire(worker,session?.url))
        },{confirm=false},destructive=true)
    if(sub.isNotBlank()){
        val title=when(sub){"account"->"Web hesabı";"customer"->"Müşteri yetkileri";"timewax"->"Timewax erişimi";else->"WhatsApp ve hatırlatmalar"}
        if(session==null||account==null)AdmSheet(title,{if(!busy)sub=""},worker.name){
            Text(when(sub){"customer"->"Bu kişiye ait BE/NL müşteri ve proje erişimleri burada yönetilir."
                "timewax"->"Bu kişiye ait salt okunur planlama erişimi burada yönetilir."
                "whatsapp"->"Bu kişiye ait telefon, iletişim izni ve hatırlatmalar burada yönetilir."
                else->"Bu kişinin portal kullanıcı hesabı ve giriş bilgileri burada yönetilir."},style=MaterialTheme.typography.bodyMedium)
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(if(session==null)"Portal bağlantısı yok." else if(conflicting||needsBinding)"Hesap bağlantısını kontrol edin." else if(loading)"Hesap doğrulanıyor…" else "Önce bu kişi için web hesabını doğrulayın. Projeleri ve saatleri göndermek gerekmez.")
            selectedAccount?.let{AdmListRow(it.optString("name"),it.optString("username")+" · seçili hesap",Icons.Default.PersonOutline)}
            if(message.isNotBlank())FinanceNotice(message,true)
            if(session==null)AdmAction("Portal bağlantısını aç",{sub="";onLink()},icon=Icons.Default.PersonOutline,primary=false,enabled=!busy)
            else if(conflicting||needsBinding){
                if(canLink)AdmAction("Mevcut hesabı doğrula",{confirmLink=true},icon=Icons.Default.Link,enabled=!busy&&!loading)
                else AdmAction("Hesap sorununu incele",{sub="";onLink()},icon=Icons.Default.PersonOutline,primary=false,enabled=!busy&&!loading)
            }else if(sub=="account"&&worker.profile.active){
                AdmField("Kullanıcı adı",username,{username=it},icon=Icons.Default.PersonOutline)
                AdmField("Şifre (en az 8 karakter)",password,{password=it},secret=true,keyboardType=KeyboardType.Password)
                val existing=WorkerAccountResolution.loginCandidate(username,users.orEmpty())
                val bindableAdmin=existing?.takeIf{it.optString("role")=="admin"&&it.optBoolean("active")}?.takeIf{row->
                    val names=state.workers.map{it.name}
                    val selected=TeamWorkerLinks.selection(ctx,session.url,names)
                    selected[worker.name].orEmpty() in listOf("",row.optString("id"))&&runCatching{
                        WorkerAccountResolution.validateChoice(worker,row.getString("id"),
                            TeamWorkerLinks.confirmed(ctx,session.url,names),selected+(worker.name to row.getString("id")),users.orEmpty())
                    }.isSuccess
                }
                if(existing==null)Row(verticalAlignment=Alignment.CenterVertically){
                    Switch(newAdmin,{newAdmin=it},enabled=!busy)
                    Text("Yönetici",modifier=Modifier.padding(start=10.dp))
                }
                val oldSource=existing?.optString("apkSourceWorker").orEmpty()
                val archived=state.workers.singleOrNull{!it.profile.active&&it.name==oldSource&&it.name!=worker.name}
                val recoverable=existing!=null&&runCatching{
                    val names=state.workers.map{it.name}
                    WorkerAccountResolution.validateRecovery(worker,existing.getString("id"),username,
                        TeamWorkerLinks.confirmed(ctx,session.url,names),TeamWorkerLinks.selection(ctx,session.url,names),users.orEmpty())
                }.isSuccess
                if(existing!=null){
                    AdmListRow(existing.optString("name"),existing.optString("username")+" · "+if(existing.optBoolean("active"))"Mevcut hesap" else "Kapalı hesap",Icons.Default.PersonOutline)
                    when{
                        archived!=null->{
                            Text("Bu giriş eski çalışan kaydına bağlı. Geçmişini koruyarak eski kaydı geri açın.",style=MaterialTheme.typography.bodySmall)
                            AdmAction("Eski kaydı geri aç",{password="";sub="";onRestoreArchived(archived)},icon=Icons.Default.History,primary=false)
                        }
                        bindableAdmin!=null->AdmAction("Mevcut yönetici hesabını bağla",{
                            scope.launch{
                                busy=true
                                try{
                                    TeamCatalogSync.bindForManagement(ctx,session,worker.name,bindableAdmin.getString("id"))
                                    password="";sub="";message="Mevcut yönetici hesabı bağlandı.";reload++
                                }catch(e:CancellationException){throw e}
                                catch(e:Exception){message=e.message.orEmpty()}
                                finally{busy=false}
                            }
                        },icon=Icons.Default.Link,enabled=!busy&&!loading)
                        recoverable->AdmAction("Mevcut hesabı yeni şifreyle aç",{recoverConfirm=existing},icon=Icons.Default.Lock,enabled=!busy&&!loading&&WorkerAccountResolution.validPassword(password))
                        else->FinanceNotice("Bu kullanıcı adı başka bir hesaba bağlı. Yeni hesap oluşturulmadı.",true)
                    }
                }else AdmAction("Portal hesabı oluştur",{
                    scope.launch{
                        busy=true;message=""
                        try{
                            TeamCatalogSync.createEmployeeAccount(ctx,session,worker.name,username,password,phone,admin=newAdmin)
                            password="";sub="";message="Portal hesabı oluşturuldu ve bağlandı.";reload++
                        }catch(e:CancellationException){throw e}
                        catch(e:Exception){message=e.message?:"Portal hesabı bekliyor. Hesap durumunu yenileyin.";reload++}
                        finally{busy=false}
                    }
                },icon=Icons.Default.PersonAdd,enabled=!busy&&!loading&&users!=null&&username.isNotBlank()&&WorkerAccountResolution.validPassword(password))
            }
        }else{
            val done:(String)->Unit={notice->sub="";message=notice;reload++}
            when(sub){
                "account"->TeamWorkerAccountEditor(session,account,{sub=""},done,allowEnable=worker.profile.active)
                "customer"->TeamCustomerAccessEditor(session,account,{sub=""},done)
                "timewax"->TeamTimewaxAccessEditor(session,{sub=""},done,onlyUserId=account.getString("id"))
                "whatsapp"->AdmSheet("WhatsApp ve hatırlatmalar",{sub=""},worker.name){
                    AdmListRow(account.optString("phone").ifBlank{"Telefon tanımlı değil"},if(account.optBoolean("whatsappOptIn"))"İletişim izni mevcut" else "İletişim izni yok",Icons.Default.Phone)
                    Text("Dil: "+account.optString("preferredLanguage","tr").uppercase())
                    AdmAction("Telefon ve iletişim izni",{sub="account"},icon=Icons.Default.Edit,primary=false)
                    AdmAction("Kişiye özel hatırlatma saatleri",{sub="";onReminders(account.getString("id"))},icon=Icons.Default.Schedule)
                }
            }
        }
    }
    recoverConfirm?.let{existing->
        AlertDialog(onDismissRequest={recoverConfirm=null},title={Text("Mevcut çalışan hesabını geri aç")},
            text={Text(worker.name+" → "+existing.optString("username")+"\n\nAynı kişiye ait olduğunu doğrulayın. Eski hesap kimliği, geçmişi ve kayıtlı telefon korunur. Şifre değişir ve eski oturumlar kapanır.")},
            confirmButton={TextButton(onClick={
                recoverConfirm=null
                if(session!=null)scope.launch{
                    busy=true;message=""
                    try{
                        TeamCatalogSync.createEmployeeAccount(ctx,session,worker.name,existing.getString("username"),password,phone,existing.getString("id"))
                        password="";sub="";message="Mevcut hesap yeni şifreyle açıldı.";reload++
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){message=e.message?:"Hesap geri açılamadı."}
                    finally{busy=false}
                }
            }){Text("Hesabı geri aç")}},dismissButton={TextButton(onClick={recoverConfirm=null}){Text("Vazgeç")}})
    }
    if(confirmLink)AlertDialog(onDismissRequest={confirmLink=false},title={Text("Web hesabını doğrula")},
        text={Text(worker.name+" → "+selectedAccount?.optString("username").orEmpty()+"\n\nYalnız hesap kimliği ve mevcut saatlik ücret sunucuda eşleştirilir. Proje ve çalışma geçmişi gönderilmez.")},
        confirmButton={TextButton(onClick={
            confirmLink=false
            if(session!=null&&canLink)scope.launch{
                busy=true;message=""
                try{TeamCatalogSync.bindForManagement(ctx,session,worker.name,selectedId);message="Hesap doğrulandı. Toplu eşitleme ayrı işlemdir.";reload++}
                catch(e:CancellationException){throw e}
                catch(e:Exception){message=e.message?:"Hesap doğrulanamadı."}
                finally{busy=false}
            }
        }){Text("Hesabı bağla")}},dismissButton={TextButton(onClick={confirmLink=false}){Text("Vazgeç")}})
}
