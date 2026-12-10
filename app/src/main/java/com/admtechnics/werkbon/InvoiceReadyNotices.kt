package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields

/** A ready notice never sends an invoice or exposes the document contents. */
internal object InvoiceReadyNotices{
    const val INTERVAL_MS=60_000L
    private val mutable=MutableStateFlow("")
    val status:StateFlow<String> = mutable
    fun clear(){mutable.value=""}

    internal fun keys(state:AppState,plans:List<WeeklyFinance.Plan>,mail:BestellingInbox.Snapshot,
        now:Instant):List<String>{
        val today=now.atZone(ZoneId.of("Europe/Brussels")).toLocalDate()
        val previous=today.minusWeeks(1)
        val freshMail=mail.checkedAt>0&&mail.checkedAt<=now.toEpochMilli()&&now.toEpochMilli()-mail.checkedAt<=600_000
        val offers=plans.flatMap{WeeklyInvoiceDrafts.offers(state,it,mail)}
        return state.invoiceDrafts.mapNotNull{draft->
            val offer=WeeklyInvoiceDrafts.currentOffer(state,draft,offers)?:return@mapNotNull null
            val source=offer.source
            if(!source.customer.workflow.whatsappUpdates)return@mapNotNull null
            val match=offer.match
            if(match==null){
                // Avoid "ready" messages during an unfinished week.
                if(source.year!=previous.get(IsoFields.WEEK_BASED_YEAR)||
                    source.week!=previous.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))return@mapNotNull null
            }else{
                val received=runCatching{Instant.parse(match.candidate.source.receivedAt)}.getOrNull()
                    ?:return@mapNotNull null
                if(!freshMail||received.isAfter(now)||received.isBefore(now.minusSeconds(172800)))return@mapNotNull null
            }
            offer.origin.key
        }.distinct().sorted().also{check(it.size<=40){"Fatura bildirim sınırı aşıldı."}}
    }

    suspend fun sync(ctx:Context,mail:BestellingInbox.Snapshot)=withContext(Dispatchers.IO){
        val session=TeamCredentials.load(ctx)
        if(session==null){mutable.value="";return@withContext}
        // Busy is a transient scan; don't cancel a valid queued order on each refresh.
        if(mail.busy)return@withContext
        try{
            val now=Instant.now()
            val keys=DataFiles.withLock{
                TeamCorrectionSync.requireFinancialStable(ctx)
                BillitInvoiceJournal.requireClear(ctx)
                val state=Store.load(ctx)
                val work=WeekStore.load(ctx);val costs=ExpenseStore.load(ctx)
                val periods=state.invoiceDrafts.filter{it.origin!=null}.map{it.year to it.week}.distinct()
                val plans=periods.filter{(y,w)->y in 1900..9999&&w in 1..LocalDate.of(y,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}
                    .map{(y,w)->val key=y.toString()+"-W"+w;WeeklyFinance.plan(state,y,w,work[key].orEmpty(),costs[key].orEmpty())}
                keys(state,plans,mail,now)
            }
            if(TeamCredentials.load(ctx)!=session)return@withContext
            val result=TeamApi(session).json("/api/admin/invoice-ready","PUT",JSONObject().put("keys",JSONArray(keys)))
            if(TeamCredentials.load(ctx)==session)
                mutable.value=if(result.getBoolean("configured"))"WhatsApp taslak bildirimi · etkin" else "WhatsApp taslak bildirimi · sunucu/şablon onayı bekliyor"
        }catch(e:CancellationException){throw e}
        catch(e:TeamApi.HttpFailure){
            mutable.value=if(e.status==404)"WhatsApp taslak bildirimi · uyumlu sunucu güncellemesi gerekli" else "WhatsApp taslak bildirimi · bağlantı kontrolü gerekli"
        }catch(_:Exception){mutable.value="WhatsApp taslak bildirimi · doğrulama bekliyor"}
    }
}
