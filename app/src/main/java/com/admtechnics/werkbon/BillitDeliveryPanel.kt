package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BillitDeliveryPanel(invoice:SentInvoice){
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    var snapshot by remember(invoice){mutableStateOf<BillitDeliverySnapshot?>(null)}
    var attempted by remember(invoice){mutableStateOf(false)}
    var busy by remember(invoice){mutableStateOf(true)}
    var message by remember(invoice){mutableStateOf("")}
    var channel by remember(invoice){mutableStateOf(BillitDeliveryChannel.PEPPOL)}
    var approved by remember(invoice){mutableStateOf(false)}
    var confirm by remember(invoice){mutableStateOf(false)}
    var emailCheck by remember(invoice){mutableStateOf("")}
    suspend fun refresh(){
        val (c,current)=withContext(Dispatchers.IO){BillitDelivery.read(ctx,Store.load(ctx),invoice)}
        attempted=withContext(Dispatchers.IO){BillitDeliveryAttempt.exists(ctx,c.partyId,invoice)}
        snapshot=current
    }
    LaunchedEffect(invoice){
        try{refresh()}catch(e:CancellationException){throw e}
        catch(_:Exception){message="Billit teslim bilgisi doğrulanamadı."}
        finally{busy=false}
    }
    AdmCard{
        AdmSection("Billit teslim durumu",Icons.Default.LocalShipping)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall)
        snapshot?.let{s->
            FinanceStatus(s.status.label,completed=s.status==BillitDeliveryStatus.DELIVERED)
            if(s.deliveryDate.isNotBlank())Text("Billit teslim tarihi: "+s.deliveryDate,style=MaterialTheme.typography.bodySmall)
            if(s.detail.isNotBlank())Text(s.detail,style=MaterialTheme.typography.bodySmall)
            if(s.paid!=null)Text(if(s.paid)"Billit ödeme durumu: ödendi" else "Billit ödeme durumu: ödenmedi",style=MaterialTheme.typography.bodySmall)
            if(attempted)FinanceNotice("Bu cihazdan gönderim denendi. Tekrar gönderim yok; sonucu Billit'ten kontrol edin.")
            if(s.canStart&&!attempted){
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    AdmAction("Peppol",{channel=BillitDeliveryChannel.PEPPOL},Modifier.weight(1f),primary=channel==BillitDeliveryChannel.PEPPOL,enabled=!busy)
                    AdmAction("E-posta",{channel=BillitDeliveryChannel.EMAIL},Modifier.weight(1f),primary=channel==BillitDeliveryChannel.EMAIL,enabled=!busy&&s.canSend(BillitDeliveryChannel.EMAIL))
                }
                if(channel==BillitDeliveryChannel.EMAIL)Text("Billit müşteri e-postası: "+s.recipientEmail,style=MaterialTheme.typography.bodySmall)
                Text("Belçika BTW kartlarında APK'dan yalnız Peppol. E-posta uygunluğu ve özel teslim istisnaları Billit'te kontrol edilir.",style=MaterialTheme.typography.bodySmall)
                AdmAction("Müşteriye teslim et",{
                    approved=false;emailCheck="";confirm=true
                },Modifier.fillMaxWidth(),Icons.Default.Send,enabled=!busy&&s.canSend(channel))
            }
        }
        AdmAction("Teslim durumunu yenile",{
            scope.launch{
                busy=true;message="";snapshot=null
                try{refresh()}catch(e:CancellationException){throw e}
                catch(_:Exception){message="Teslim durumu doğrulanamadı."}
                finally{busy=false}
            }
        },Modifier.fillMaxWidth(),Icons.Default.Refresh,primary=false,enabled=!busy)
    }
    val selected=snapshot
    if(confirm&&selected!=null)AdmSheet("Müşteriye gerçek fatura teslimi",{confirm=false},"Billit · "+channel.label){
        Text(invoice.invoiceNumber+" · "+invoice.customerName,style=MaterialTheme.typography.titleMedium)
        Text("Müşteri BTW: "+selected.recipientVat,style=MaterialTheme.typography.bodySmall)
        FinanceAmountRow("Fatura toplamı",invoice.amount,strong=true)
        FinanceNotice("Gerçek müşteriye mevcut fatura iletilecek. Yeni fatura oluşturulmaz. Billit otomatik gönderimi kapalı olmalı; başka cihazdan aynı gönderimi başlatmayın.",true)
        if(channel==BillitDeliveryChannel.EMAIL){
            Text("Alıcı: "+selected.recipientEmail)
            AdmField("Alıcı e-postasını doğrula",emailCheck,{emailCheck=it},icon=Icons.Default.Email)
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Checkbox(approved,{approved=it})
            Text("Alıcıyı, uygun yasal teslim kanalını ve otomatik gönderimin kapalı olduğunu kontrol ettim. Bu teslimi onaylıyorum.",style=MaterialTheme.typography.bodySmall)
        }
        AdmAction("Onayla · müşteriye gönder",{
            val method=channel;confirm=false;busy=true;message=""
            scope.launch{
                var acquired=false
                try{
                    TeamCorrectionSync.beginInvoice(ctx);acquired=true
                    withContext(Dispatchers.IO){BillitDelivery.send(ctx,invoice,selected,method)}
                    message="Gönderim isteği Billit tarafından kabul edildi. Teslim sonucu ayrıca doğrulanır."
                }catch(e:CancellationException){throw e}
                catch(_:Exception){message="Gönderim sonucu belirsiz veya bilgiler değişti. Billit'ten kontrol edin; otomatik tekrar yapılmayacak."}
                finally{
                    if(acquired)TeamCorrectionSync.endInvoice()
                    snapshot=null
                    try{refresh()}catch(e:CancellationException){throw e}
                    catch(_:Exception){/* keep uncertainty notice */}
                    busy=false
                }
            }
        },Modifier.fillMaxWidth(),Icons.Default.Send,enabled=approved&&!busy&&!attempted&&selected.canSend(channel)&&
            (channel!=BillitDeliveryChannel.EMAIL||emailCheck.trim()==selected.recipientEmail))
        AdmAction("Vazgeç",{confirm=false},Modifier.fillMaxWidth(),primary=false)
    }
}
