package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BillitLivePanel(state:AppState){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var key by remember{mutableStateOf("")}
    var party by remember{mutableStateOf("")}
    var saved by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf("")}
    var company by remember{mutableStateOf<BillitCompany?>(null)}
    var search by remember{mutableStateOf("")}
    var searchByReference by remember{mutableStateOf(false)}
    var results by remember{mutableStateOf<List<BillitExistingOrder>?>(null)}
    LaunchedEffect(Unit){
        try{
            val c=withContext(Dispatchers.IO){BillitLiveCredentials.load(ctx)}
            if(c!=null){party=c.partyId;saved=true}
        }catch(e:CancellationException){throw e}
        catch(_:Exception){error="Canlı bağlantı yeniden doğrulanmalı."}
        finally{busy=false}
    }
    AdmCard{
        AdmSection("Canlı Billit hesabı",Icons.Default.Shield)
        Text("Bu panel yalnızca hesabı doğrular ve mevcut faturaları okur. Test anahtarlarından ayrıdır. Gerçek fatura oluşturma Faturalar ekranında ayrı onay gerektirir.",style=MaterialTheme.typography.bodySmall)
        Text(if(saved)"Bu cihazda şifreli canlı bağlantı var." else "Canlı bağlantı henüz kaydedilmedi.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        AdmField("Canlı API anahtarı",key,{key=it;company=null;results=null},icon=Icons.Default.Key,secret=true,placeholder=if(saved)"Kaydedilmiş anahtarı kullanmak için boş bırak" else "")
        AdmField("Canlı Party ID",party,{party=it;company=null;results=null},icon=Icons.Default.Business,keyboardType=KeyboardType.Number)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        AdmAction("Canlı hesabı doğrula ve kaydet",{
            val typedKey=key.trim();val typedParty=party.trim()
            scope.launch{
                busy=true;error="";company=null;results=null
                try{
                    val verified=withContext(Dispatchers.IO){
                        val c=if(typedKey.isNotBlank())BillitLiveConnection(typedKey,typedParty)
                            else BillitLiveCredentials.load(ctx)?.also{require(it.partyId==typedParty){"Party ID değiştiğinde yeni canlı anahtar girin."}}
                                ?:error("Canlı API anahtarını girin.")
                        val found=BillitLiveReadOnly.verify(c,state)
                        BillitLiveCredentials.save(ctx,c)
                        found
                    }
                    company=verified;key="";saved=true
                }catch(e:CancellationException){throw e}
                catch(_:Exception){error="Canlı firma doğrulanamadı. API erişimini, canlı anahtarı, Party ID ve firma BTW numarasını kontrol edin."}
                finally{busy=false}
            }
        },Modifier.fillMaxWidth(),Icons.Default.Check,enabled=!busy&&party.isNotBlank()&&(key.isNotBlank()||saved))
        company?.let{c->
            Text(c.name+" · "+c.vat,style=MaterialTheme.typography.titleSmall)
            Text("Firma doğrulandı · yalnız okuma",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
        }
        if(saved)TextButton(onClick={
            scope.launch{
                busy=true;error=""
                try{withContext(Dispatchers.IO){BillitLiveCredentials.clear(ctx)};saved=false;key="";party="";company=null;results=null}
                catch(e:CancellationException){throw e}
                catch(_:Exception){error="Bağlantı kaldırılamadı."}
                finally{busy=false}
            }
        },enabled=!busy){Text("Canlı bağlantıyı bu cihazdan kaldır")}
    }
    if(saved)AdmCard{
        AdmSection("Mevcut fatura kontrolü",Icons.Default.Search)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            AdmAction("Fatura no",{searchByReference=false;results=null},Modifier.weight(1f),primary=!searchByReference,enabled=!busy)
            AdmAction("Referans",{searchByReference=true;results=null},Modifier.weight(1f),primary=searchByReference,enabled=!busy)
        }
        AdmField(if(searchByReference)"Tam referans" else "Tam fatura numarası",search,{search=it;results=null},icon=Icons.Default.Tag)
        AdmAction("Billit'te ara",{
            val value=search.trim();val property=if(searchByReference)"Reference" else "OrderNumber"
            scope.launch{
                busy=true;error="";results=null
                try{results=withContext(Dispatchers.IO){
                    val c=BillitLiveCredentials.load(ctx)?:error("Canlı bağlantı yok.")
                    BillitLiveReadOnly.find(c,state,property,value)
                }}
                catch(e:CancellationException){throw e}
                catch(_:Exception){error="Arama doğrulanamadı. Bağlantıyı ve tam numarayı kontrol edin."}
                finally{busy=false}
            }
        },Modifier.fillMaxWidth(),Icons.Default.Search,enabled=!busy&&search.isNotBlank())
        results?.let{items->
            if(items.isEmpty())Text("Bu tam numara/referansla kayıt bulunamadı. Farklı numaralı eski kayıtlar yine kontrol edilmeli.",style=MaterialTheme.typography.bodySmall)
            else items.forEach{r->
                AdmListRow(r.number,"Billit ID "+r.id+" · "+when(r.sent){true->"Gönderilmiş";false->"Gönderilmemiş";null->"Teslim durumu bilinmiyor"},Icons.Default.ReceiptLong)
            }
        }
        Text("Bu kontrol mevcut Billit kayıtlarını değiştirmez ve tek başına yeni fatura gönderimine izin vermez.",style=MaterialTheme.typography.bodySmall)
    }
}
