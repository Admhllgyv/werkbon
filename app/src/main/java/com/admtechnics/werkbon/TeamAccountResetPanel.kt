package com.admtechnics.werkbon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Explicit account-only reset. Keep user IDs and historical work intact. */
@Composable
internal fun TeamAccountResetPanel(session:TeamConnection,users:List<JSONObject>,enabled:Boolean,onDone:(String)->Unit){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var confirm by remember{mutableStateOf(false)}
    var running by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val accounts=TeamStaffRoster.employeeAccounts(users).filter{it.optBoolean("active")}
    AdmAction("Çalışan portal hesaplarını kapat",{confirm=true},icon=Icons.Default.Lock,primary=false,
        enabled=enabled&&!running&&accounts.isNotEmpty())
    Text("Bu işlem yalnız çalışan girişlerini kapatır. Yönetici, APK çalışanları ve geçmiş kayıtlar korunur. Bağlı hesapları çalışan kartından yeni şifreyle tekrar açabilirsiniz.",style=MaterialTheme.typography.bodySmall)
    if(running)LinearProgressIndicator()
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Çalışan portal hesaplarını kapat")},
        text={Text("Şu ${accounts.size} etkin çalışan hesabının oturumları kapatılacak:\n"+
            accounts.joinToString("\n"){it.optString("username")}+
            "\n\nAPK çalışma kayıtları ve yönetici hesabı değişmeyecek.")},
        confirmButton={TextButton(onClick={
            confirm=false
            scope.launch{
                running=true;error=""
                var closed=0
                try{
                    check(TeamCredentials.load(ctx)==session&&!TeamRestoreGate.paused(ctx)){"Portal bağlantısı değişti veya duraklatıldı."}
                    val api=TeamApi(session)
                    val rows=api.json("/api/admin/users").getJSONArray("users")
                    val fresh=TeamStaffRoster.employeeAccounts((0 until rows.length()).map{rows.getJSONObject(it)})
                    val ids=accounts.map{it.getString("id")}.toSet()
                    val targets=fresh.filter{it.getString("id") in ids}
                    check(targets.size==ids.size&&targets.all{row->accounts.any{it.getString("id")==row.getString("id")&&it.optString("username")==row.optString("username")}}){"Hesap listesi değişti. Yenileyip tekrar kontrol edin."}
                    for(row in targets){
                        check(TeamCredentials.load(ctx)==session&&!TeamRestoreGate.paused(ctx)){"Portal bağlantısı değişti."}
                        if(!row.optBoolean("active")){closed++;continue}
                        val result=api.json("/api/admin/users/"+TeamApi.id(row.getString("id")),"PUT",JSONObject().put("active",false)).getJSONObject("user")
                        require(result.getString("id")==row.getString("id")&&!result.getBoolean("active")){"Hesap kapatma doğrulanamadı."}
                        closed++
                    }
                    onDone("$closed çalışan hesabı kapatıldı. APK kayıtları korundu.")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error="$closed/${accounts.size} hesap kapatıldı. "+(e.message?:"Kalan hesaplar doğrulanamadı.")}
                finally{running=false}
            }
        }){Text("Hesapları kapat")}},dismissButton={TextButton(onClick={confirm=false}){Text("Vazgeç")}})
}
