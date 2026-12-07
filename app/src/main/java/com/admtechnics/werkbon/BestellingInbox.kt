package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.Instant
import java.time.temporal.IsoFields
import java.util.Locale
import kotlin.math.abs

internal data class BestellingMailSource(
    val messageId:String,val partId:String,val filename:String,val receivedAt:String,val sender:String,
    val customerNames:List<String>,val subject:String,val size:Int
) {
    val key get()="$messageId:$partId"
    companion object {
        fun parse(j:JSONObject):BestellingMailSource {
            val names=j.getJSONArray("customerNames")
            val source=BestellingMailSource(TeamApi.id(j.getString("messageId")),j.getString("partId"),j.getString("filename"),
                j.getString("receivedAt"),j.getString("sender"),(0 until names.length()).map{names.getString(it)},
                j.getString("subject"),j.getInt("size"))
            require(Regex("(?:\\d{1,4}(?:\\.\\d{1,4}){0,7})?").matches(source.partId)&&source.size in 1..3*1024*1024)
            Instant.parse(source.receivedAt)
            require(source.customerNames.isNotEmpty()&&source.customerNames.size<=20&&source.customerNames.distinct().size==source.customerNames.size)
            return source
        }
    }
}
internal data class BestellingMailCandidate(val source:BestellingMailSource,val order:Bestelling?,val failure:String="")
internal data class BestellingMailMatch(val candidate:BestellingMailCandidate,val proforma:Proforma?,val reason:String) {
    val ready get()=proforma!=null
}

/** Pure matcher. Mail sender, year inference and parsed document never authorize a payment by themselves. */
internal object BestellingMailMatching {
    fun tracked(state:AppState):List<String> = state.customers.filter{
        it.workflow.bestellingMailTracking && it.workflow.bestellingRequired
    }.map{it.name}.distinct().sorted()
    private fun vat(v:String)=v.filter{it.isLetterOrDigit()}.uppercase(Locale.ROOT)
    private fun orderNumber(reference:String)=reference.substringBefore('/').trim().uppercase(Locale.ROOT)
    private fun sameReference(a:String,b:String)=a.replace(Regex("\\s+"),"").equals(b.replace(Regex("\\s+"),""),true)
    fun match(state:AppState,candidate:BestellingMailCandidate):BestellingMailMatch {
        fun no(reason:String)=BestellingMailMatch(candidate,null,reason)
        val order=candidate.order?:return no(candidate.failure.ifBlank{"PDF okunamadı; manuel kontrol gerekli."})
        if(!order.amount.isFinite()||order.amount<=0||order.week !in 1..53)return no("Sipariş tutarı veya haftası geçersiz.")
        val project=state.projects.singleOrNull{it.code.trim().equals(order.project,true)}
            ?:return no("Proje yok veya proje kodu belirsiz.")
        val customer=state.customers.singleOrNull{it.name==project.customerName}
            ?:return no("Kesin müşteri kartı bulunamadı.")
        val customerVat=vat(customer.btw)
        if(customer.name !in tracked(state)||customer.name !in candidate.source.customerNames||customerVat.isBlank())
            return no("Müşteri, gönderici veya BTW eşleşmedi.")
        if(state.sentInvoices.any{orderNumber(it.reference)==order.order.uppercase(Locale.ROOT)})
            return no("Sipariş numarası daha önce faturalandı.")
        val possible=state.proformas.filter{r->
            !r.testArchived&&r.invoiceNumber.isBlank()&&r.week==order.week&&r.year in 2000..2100&&
                r.week<=LocalDate.of(r.year,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)&&
                (order.year==null||r.year==order.year)&&resolveProject(state,r.projectName)==project&&
                requiresProforma(state,r)&&r.customerVat.isNotBlank()&&vat(r.customerVat)==customerVat&&
                r.subtotal.isFinite()&&abs(r.subtotal-order.amount)<.005&&
                (r.reference.isBlank()||sameReference(r.reference,order.reference))
        }
        val record=possible.singleOrNull()?:return no(if(possible.isEmpty())"Proje, hafta, yıl, BTW ve tutara uyan açık proforma yok." else "Birden fazla proforma eşleşti; manuel kontrol gerekli.")
        if(state.proformas.count{it.id==record.id}!=1)return no("Proforma kimliği belirsiz.")
        if(state.proformas.any{it.id!=record.id&&orderNumber(it.reference)==order.order.uppercase(Locale.ROOT)})
            return no("Sipariş numarası başka bir belgede kayıtlı.")
        if(BillitManager.duplicateWork(state,TeamProjectKeys.label(project),record.year,record.week)!=null)
            return no("Bu çalışma dönemi daha önce faturalandı.")
        return BestellingMailMatch(candidate,record,if(order.year==null)"Tek proforma adayı · PDF yılı yok; yılı doğrulayın." else "Proje, hafta, yıl, BTW ve tutar eşleşti · kaynağı doğrulayın.")
    }
    fun matches(state:AppState,candidates:List<BestellingMailCandidate>):List<BestellingMailMatch> {
        val raw=candidates.map{match(state,it)}
        return raw.map{m->
            val p=m.proforma
            val order=m.candidate.order
            val otherOrder=raw.any{n->n!==m&&n.proforma?.id==p?.id&&n.candidate.order!=order}
            val reusedNumber=raw.any{n->n!==m&&order!=null&&n.candidate.order?.order==order.order&&n.candidate.order!=order}
            if(p!=null&&(otherOrder||reusedNumber))m.copy(proforma=null,reason="Aynı sipariş/proforma için çelişen PDF'ler var; manuel kontrol gerekli.") else m
        }.distinctBy { m -> if(m.ready) listOf(m.proforma?.id,m.candidate.order) else listOf(m.candidate.source.key) }
    }
}

/** Foreground-only private inbox: parsed metadata in memory, no mail credentials or PDFs in backup. */
internal object BestellingInbox {
    const val INTERVAL_MS=300_000L
    data class Snapshot(val configured:Boolean=false,val busy:Boolean=false,val candidates:List<BestellingMailCandidate> = emptyList(),
        val checkedAt:Long=0,val truncated:Boolean=false,val message:String="",val alertsConfigured:Boolean=false)
    private val mutable=MutableStateFlow(Snapshot())
    val snapshot:StateFlow<Snapshot> = mutable
    private val mutex=Mutex()
    private var lastSession:TeamConnection?=null
    private var lastNames:List<String> = emptyList()
    fun clear(){mutable.value=Snapshot()}
    suspend fun refresh(ctx:Context)=mutex.withLock{
        withContext(Dispatchers.IO){
            val session=TeamCredentials.load(ctx)
            val names=BestellingMailMatching.tracked(Store.load(ctx))
            if(session==null){clear();lastSession=null;lastNames=emptyList();return@withContext}
            val old=if(lastSession==session&&lastNames==names)mutable.value else Snapshot()
            lastSession=session;lastNames=names
            mutable.value=old.copy(busy=true,message="")
            try {
                val api=TeamApi(session)
                val namesJson=JSONArray(names)
                // Publish even an empty list, so turning off the last customer stops server monitoring.
                val policy=api.json("/api/admin/bestelling-mail/policies","PUT",JSONObject().put("customerNames",namesJson))
                check(policy.optBoolean("ok"))
                val alerts=policy.optBoolean("alertsConfigured")
                if(names.isEmpty()){clear();return@withContext}
                val result=api.json("/api/admin/bestelling-mail/scan","POST",JSONObject().put("customerNames",namesJson))
                if(!result.getBoolean("configured")){
                    mutable.value=Snapshot(message="Bestelling posta bağlantısı henüz etkin değil.")
                    return@withContext
                }
                val rows=result.getJSONArray("candidates")
                require(rows.length()<=12){"Posta aday sınırı aşıldı."}
                val sources=(0 until rows.length()).map{BestellingMailSource.parse(rows.getJSONObject(it))}
                require(sources.map{it.key}.distinct().size==sources.size)
                require(sources.all{source->source.customerNames.all{it in names}})
                val prior=old.candidates.associateBy{it.source}
                val candidates=sources.map{source->
                    prior[source]?.takeIf{it.order!=null}?:try{
                        val bytes=api.bestellingPdf(namesJson,source.messageId,source.partId)
                        check(bytes.size==source.size){"Posta eki değişti."}
                        BestellingMailCandidate(source,BestellingReader.readMailPdf(ctx,bytes))
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){BestellingMailCandidate(source,null,"PDF okunamadı; eki manuel kontrol edin.")}
                }
                if(TeamCredentials.load(ctx)!=session||BestellingMailMatching.tracked(Store.load(ctx))!=names){clear();return@withContext}
                mutable.value=Snapshot(configured=true,candidates=candidates,checkedAt=System.currentTimeMillis(),truncated=result.getBoolean("truncated"),alertsConfigured=alerts)
            }catch(e:CancellationException){clear();throw e}
            catch(e:Exception){mutable.value=Snapshot(message="Bestelling posta kontrolü tamamlanamadı. Bağlantıyı kontrol edin.")}
        }
    }
}
