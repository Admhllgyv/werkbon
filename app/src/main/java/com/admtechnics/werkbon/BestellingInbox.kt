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
import java.security.MessageDigest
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
internal data class BestellingMailCandidate(val source:BestellingMailSource,val order:Bestelling?,val failure:String="",val pdfSha256:String?=null)
internal data class BestellingMailMatch(val candidate:BestellingMailCandidate,val proforma:Proforma?,val reason:String, val direct:WeeklyFinance.Source?=null) {
    val ready get()=proforma!=null||direct!=null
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
        val project=state.projectsForCode(order.project).singleOrNull()
            ?:return no("Proje yok veya proje kodu belirsiz.")
        val customer=customerForProject(state,TeamProjectKeys.label(project))
            ?:return no("Kesin müşteri kartı bulunamadı.")
        val customerVat=vat(customer.btw)
        if(customer.name !in tracked(state)||customer.name !in candidate.source.customerNames||customerVat.isBlank())
            return no("Müşteri, gönderici veya BTW eşleşmedi.")
        if(state.billingInvoices.any{orderNumber(it.reference)==order.order.uppercase(Locale.ROOT)})
            return no("Sipariş numarası daha önce faturalandı.")
        if(!customer.proformaRequired)return no("Proformasız müşteri · Faturalar ekranında siparişin çalışma haftasını açın.")
        val possible=state.billingProformas.filter{r->
            !r.testArchived&&r.invoiceNumber.isBlank()&&r.week==order.week&&r.year in 2000..2100&&
                r.week<=LocalDate.of(r.year,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)&&
                (order.year==null||r.year==order.year)&&resolveProject(state,r.projectName)==project&&
                requiresProforma(state,r)&&r.customerVat.isNotBlank()&&vat(r.customerVat)==customerVat&&
                r.subtotal.isFinite()&&abs(r.subtotal-order.amount)<.005&&
                (r.reference.isBlank()||sameReference(r.reference,order.reference))
        }
        val record=possible.singleOrNull()?:return no(if(possible.isEmpty())"Proje, hafta, yıl, BTW ve tutara uyan açık proforma yok." else "Birden fazla proforma eşleşti; manuel kontrol gerekli.")
        if(state.proformas.count{it.id==record.id}!=1)return no("Proforma kimliği belirsiz.")
        if(state.billingProformas.any{it.id!=record.id&&orderNumber(it.reference)==order.order.uppercase(Locale.ROOT)})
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
            val differentFile=raw.any{n->n!==m&&order!=null&&n.candidate.order==order&&
                n.candidate.pdfSha256!=null&&m.candidate.pdfSha256!=null&&n.candidate.pdfSha256!=m.candidate.pdfSha256}
            if(p!=null&&(otherOrder||reusedNumber||differentFile))m.copy(proforma=null,reason="Aynı sipariş/proforma için çelişen PDF'ler var; manuel kontrol gerekli.") else m
        }.distinctBy { m -> if(m.ready) listOf(m.proforma?.id,m.candidate.order) else listOf(m.candidate.source.key) }
    }
}

/** Foreground-only private inbox: parsed metadata in memory, no mail credentials or PDFs in backup. */
internal object BestellingInbox {
    const val INTERVAL_MS=300_000L
    private const val MAX_CANDIDATES=48
    private const val MAX_TOTAL_PDF=32*1024*1024
    data class Snapshot(val configured:Boolean=false,val busy:Boolean=false,val candidates:List<BestellingMailCandidate> = emptyList(),
        val checkedAt:Long=0,val truncated:Boolean=false,val message:String="",val alertsConfigured:Boolean=false)
    private val mutable=MutableStateFlow(Snapshot())
    val snapshot:StateFlow<Snapshot> = mutable
    private val mutex=Mutex()
    private var lastSession:TeamConnection?=null
    private var lastNames:List<String> = emptyList()
    fun clear(){mutable.value=Snapshot()}
    internal fun digest(bytes:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 0xff)}
    internal fun requireSamePdf(candidate:BestellingMailCandidate,bytes:ByteArray){
        check(candidate.pdfSha256?.matches(Regex("[a-f0-9]{64}"))==true&&bytes.size==candidate.source.size&&digest(bytes)==candidate.pdfSha256){
            "Bestelling PDF eki değişti. Postayı yeniden kontrol edin."
        }
    }
    fun reviewMatches(state:AppState,current:Snapshot):List<BestellingMailMatch>{
        return BestellingMailMatching.matches(state,current.candidates).map { reviewEvidence(current,it) }
    }
    private fun reviewEvidence(current:Snapshot,match:BestellingMailMatch):BestellingMailMatch {
        if(!match.ready)return match
        val reason=when{
            !current.configured||current.busy||current.truncated||current.message.isNotBlank()->
                "Tam posta taraması doğrulanmadı. Manuel PDF kontrolü gerekli."
            match.candidate.pdfSha256?.matches(Regex("[a-f0-9]{64}"))!=true->
                "PDF içeriği doğrulanamadı. Postayı yenileyin."
            current.candidates.any{other->other.order==null&&
                other.source.customerNames.any{it in match.candidate.source.customerNames}}->
                "Aynı müşteri kapsamında okunamayan sipariş PDF'si var. Önce eki kontrol edin."
            else->return match
        }
        return match.copy(proforma=null,direct=null,reason=reason)
    }
    /** A proforma-free customer still needs an exact-year order if its policy requires one. */
    fun directOrder(state:AppState,current:Snapshot,source:WeeklyFinance.Source):BestellingMailMatch? {
        val customer=source.customer
        if(customer.proformaRequired||customer.name !in BestellingMailMatching.tracked(state))return null
        val scoped=current.candidates.filter{candidate->
            val order=candidate.order
            customer.name in candidate.source.customerNames&&order!=null&&
                state.projectsForCode(order.project).singleOrNull()==source.project&&order.week==source.week&&
                (order.year==source.year||order.year==null)&&order.amount.isFinite()&&
                kotlin.math.abs(order.amount-source.subtotal)<.005
        }
        val candidate=scoped.distinctBy{it.order to it.pdfSha256}.singleOrNull()?:return null
        val order=candidate.order?:return null
        if(order.year!=source.year)return null
        fun sameNumber(reference:String)=reference.substringBefore('/').trim().equals(order.order,true)
        if(state.billingInvoices.any{sameNumber(it.reference)}||state.billingProformas.any{sameNumber(it.reference)}||
            current.candidates.any{it.order?.order.equals(order.order,true)&&
                (it.order!=order||it.pdfSha256!=candidate.pdfSha256)})return null
        return reviewEvidence(current,BestellingMailMatch(candidate,null,"Bestelling ve haftalık çalışma eşleşti.",source))
            .takeIf{it.ready}
    }
    /** One reader for ordinary foreground scan and the uncached final review.
     * Provider boundaries are injectable for regression tests, not in production UI. */
    internal suspend fun readScan(ctx:Context,names:List<String>,result:JSONObject,
        previous:Snapshot=Snapshot(),alerts:Boolean=false,
        download:suspend (BestellingMailSource)->ByteArray):Snapshot {
        if(!result.getBoolean("configured"))return Snapshot(message="Bestelling posta bağlantısı henüz etkin değil.")
        val rows=result.getJSONArray("candidates")
        require(rows.length()<=MAX_CANDIDATES){"Posta aday sınırı aşıldı."}
        val sources=(0 until rows.length()).map{BestellingMailSource.parse(rows.getJSONObject(it))}
        require(sources.map{it.key}.distinct().size==sources.size)
        require(sources.all{source->source.customerNames.all{it in names}})
        require(sources.sumOf{it.size.toLong()}<=MAX_TOTAL_PDF){"Posta eklerinin toplam boyutu sınırı aştı."}
        val prior=previous.candidates.associateBy{it.source}
        val candidates=sources.map{source->
            prior[source]?.takeIf{it.order!=null&&it.pdfSha256!=null}?:try{
                val bytes=download(source)
                check(bytes.size==source.size){"Posta eki değişti."}
                BestellingMailCandidate(source,BestellingReader.readMailPdf(ctx,bytes),pdfSha256=digest(bytes))
            }catch(e:CancellationException){throw e}
            catch(e:Exception){BestellingMailCandidate(source,null,"PDF okunamadı; eki manuel kontrol edin.")}
        }
        return Snapshot(configured=true,candidates=candidates,checkedAt=System.currentTimeMillis(),
            truncated=result.getBoolean("truncated"),alertsConfigured=alerts)
    }
    internal fun requireMatchingReview(state:AppState,current:Snapshot,expected:BestellingMailMatch,
        directSource:WeeklyFinance.Source?=null):BestellingMailMatch {
        val actual=if(expected.direct==null)reviewMatches(state,current).singleOrNull{
            it.ready&&it.candidate==expected.candidate&&it.proforma==expected.proforma
        }else directSource?.let{directOrder(state,current,it)}
        return actual?.takeIf{it.candidate==expected.candidate&&it.proforma==expected.proforma&&it.direct==expected.direct}?:error("Bestelling eki veya haftalık belge kaynağı değişti; yeniden kontrol edin.")
    }
    internal suspend fun verifyFreshUsing(expected:BestellingMailMatch,state:()->AppState,
        current:Snapshot,loadFresh:suspend ()->Snapshot):Snapshot {
        requireMatchingReview(state(),current,expected)
        val fresh=loadFresh()
        requireMatchingReview(state(),fresh,expected)
        return fresh
    }
    /** Last read-only gate before Billit reserves the durable financial intent.
     * Re-read the bounded mailbox and ALL its relevant PDF bytes without cache.
     * A new conflicting order, revoked scope, unreadable attachment, changed
     * source or proforma aborts before any Billit invoice POST or journal entry. */
    suspend fun verifyBeforeIssue(ctx:Context,expected:BestellingMailMatch)=mutex.withLock{
        withContext(Dispatchers.IO){
            try{
                val session=TeamCredentials.load(ctx)?:error("Ekip bağlantısı yok.")
                val names=BestellingMailMatching.tracked(Store.load(ctx))
                check(lastSession==session&&lastNames==names){"Posta bağlantısı veya takip kapsamı değişti."}
                val current=mutable.value
                val api=TeamApi(session)
                val namesJson=JSONArray(names)
                fun verify(snapshot:Snapshot) {
                    val state=Store.load(ctx)
                    val source=expected.direct?.let{prior->
                        val period="${prior.year}-W${prior.week}"
                        WeeklyFinance.plan(state,prior.year,prior.week,WeekStore.load(ctx)[period].orEmpty(),
                            ExpenseStore.load(ctx)[period].orEmpty()).sources.singleOrNull{it.key==prior.key}
                    }
                    requireMatchingReview(state,snapshot,expected,source)
                }
                verify(current)
                val fresh=run {
                    val result=api.json("/api/admin/bestelling-mail/scan","POST",JSONObject().put("customerNames",namesJson))
                    readScan(ctx,names,result,alerts=current.alertsConfigured){source->
                        api.bestellingPdf(namesJson,source.messageId,source.partId)
                    }
                }
                check(TeamCredentials.load(ctx)==session&&BestellingMailMatching.tracked(Store.load(ctx))==names&&mutable.value==current){
                    "Posta bağlantısı değişti. Yeniden kontrol edin."
                }
                verify(fresh)
                mutable.value=fresh
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                mutable.value=Snapshot(message="Fatura öncesi Bestelling kontrolü başarısız. Postayı yenileyin.")
                throw e
            }
        }
    }
    /** Verify exact bytes from the allowed source before opening invoice review. */
    suspend fun verifySelection(ctx:Context,expected:BestellingMailMatch):BestellingMailMatch=mutex.withLock{
        withContext(Dispatchers.IO){
            try{
                val session=TeamCredentials.load(ctx)?:error("Ekip bağlantısı yok.")
                val names=BestellingMailMatching.tracked(Store.load(ctx))
                check(lastSession==session&&lastNames==names){"Posta bağlantısı veya takip kapsamı değişti."}
                val current=mutable.value
                requireMatchingReview(Store.load(ctx),current,expected)
                val source=expected.candidate.source
                val bytes=TeamApi(session).bestellingPdf(JSONArray(names),source.messageId,source.partId)
                requireSamePdf(expected.candidate,bytes)
                check(TeamCredentials.load(ctx)==session&&BestellingMailMatching.tracked(Store.load(ctx))==names&&mutable.value==current){
                    "Posta bağlantısı değişti. Yeniden kontrol edin."
                }
                requireMatchingReview(Store.load(ctx),current,expected)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                mutable.value=Snapshot(message="Seçilen Bestelling eki doğrulanamadı. Postayı yeniden kontrol edin.")
                throw e
            }
        }
    }
    suspend fun refresh(ctx:Context)=mutex.withLock{
        withContext(Dispatchers.IO){
            val session=TeamCredentials.load(ctx)
            val names=BestellingMailMatching.tracked(Store.load(ctx))
            if(session==null){
                lastSession=null;lastNames=emptyList()
                mutable.value=Snapshot(message=if(names.isEmpty())"" else "Bestelling postasını okumak için Ekip portalına bağlanın.")
                return@withContext
            }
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
                val scanned=readScan(ctx,names,result,old,alerts){source->
                    api.bestellingPdf(namesJson,source.messageId,source.partId)
                }
                if(TeamCredentials.load(ctx)!=session||BestellingMailMatching.tracked(Store.load(ctx))!=names){clear();return@withContext}
                mutable.value=scanned
            }catch(e:CancellationException){clear();throw e}
            catch(e:Exception){mutable.value=Snapshot(message="Bestelling posta kontrolü tamamlanamadı. Bağlantıyı kontrol edin.")}
        }
    }
}
