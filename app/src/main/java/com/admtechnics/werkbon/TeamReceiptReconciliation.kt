package com.admtechnics.werkbon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.math.BigDecimal
import java.security.MessageDigest

/** Read-only comparison: the APK remains authoritative. Never repair, ACK or
 * import by matching an amount, date, label, OCR text, or approximate identity. */
internal object TeamReceiptReconciliation {
    enum class Kind(val label:String) {
        MATCH("Eşleşiyor"),
        WAITING("Portalda bekliyor"),
        CANCELLED("İptal edilmiş · telefonda yok"),
        MISSING_LOCAL("Telefonda eksik"),
        MISSING_REMOTE("Portalda bulunamadı"),
        DIFFERENT("Bilgiler farklı"),
        CANCELLED_LOCAL("İptal edilmiş fiş telefonda var"),
        PENDING("Yarım kalan portal düzeltmesi"),
        DUPLICATE("Telefonda çift kayıt"),
        LEGACY("Eski kaynak kimliği · doğrulanamadı");
        val issue get()=this !in setOf(MATCH,WAITING,CANCELLED)
    }
    data class Finding(val id:String,val kind:Kind,val local:String?,val remote:String?,val detail:String)
    data class Report(val findings:List<Finding>,val manualCount:Int,val pendingLocal:Boolean) {
        val issues get()=findings.filter{it.kind.issue}
        val matched get()=findings.count{it.kind==Kind.MATCH}
        val waiting get()=findings.count{it.kind==Kind.WAITING}
        val cancelled get()=findings.count{it.kind==Kind.CANCELLED}
    }
    private data class Local(val week:String,val row:Expense)
    private fun JSONObject.nullString(key:String):String?=if(isNull(key))null else getString(key)
    private fun cents(amount:Double):Long?=runCatching{
        require(amount.isFinite()&&amount>0&&amount<=1_000_000)
        BigDecimal.valueOf(amount).movePointRight(2).longValueExact()
    }.getOrNull()
    private fun hash(ctx:Context,image:String):String?=runCatching {
        require(image.matches(Regex("[A-Za-z0-9_.-]+"))&&image !in listOf(".",".."))
        val file=DataFiles.resolve(ctx,"receipts/$image")
        require(file.isFile&&file.length() in 1L..8L*1024*1024)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->
            val buffer=ByteArray(8192)
            while(true){val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
        }
        digest.digest().joinToString(""){"%02x".format(it.toInt() and 0xff)}
    }.getOrNull()
    private fun localText(l:Local):String =
        listOf(l.row.project,l.row.receiptDate.ifBlank{l.week},l.row.category,money(l.row.amount)).joinToString(" · ")
    private fun remoteText(r:JSONObject):String =
        listOfNotNull(r.nullString("projectLabel"),r.nullString("receiptDate"),r.getString("category").takeIf{it.isNotBlank()},
            if(r.isNull("amountCents"))null else money(r.getLong("amountCents")/100.0)).joinToString(" · ")
            .ifBlank{"Fiş bilgisi henüz tamamlanmamış"}
    suspend fun load(ctx:Context,session:TeamConnection):Report=withContext(Dispatchers.IO){
        check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}
        val remote=TeamApi(session).json("/api/admin/receipts/reconciliation")
        DataFiles.withLock {
            check(TeamCredentials.load(ctx)==session){"Portal bağlantısı değişti."}
            compare(ctx,remote)
        }
    }
    internal fun compare(ctx:Context,payload:JSONObject):Report=DataFiles.withLock{
        check(payload.getInt("version")==1&&payload.getBoolean("complete")){"Tam fiş listesi alınamadı."}
        val array=payload.getJSONArray("receipts")
        require(array.length()<=5000)
        val remote=(0 until array.length()).map{array.getJSONObject(it)}
        val ids=remote.map{it.getString("id")}
        require(ids.all{it.matches(Regex("[a-f0-9]{32}"))}&&ids.toSet().size==ids.size){"Portal fiş kimlikleri geçersiz veya çift."}
        val statuses=setOf("draft","submitted","approved","imported","cancelled")
        remote.forEach{row->
            require(row.getString("status") in statuses&&row.getInt("revision")>=1)
            require(row.has("receiptDate")&&row.has("projectId")&&row.has("projectLabel")&&row.has("amountCents")&&
                row.has("binding")&&row.has("photoSha256"))
            row.getBoolean("confirmed");row.getBoolean("originalAvailable");row.getBoolean("correctionPending")
            row.getString("category")
            row.nullString("photoSha256")?.let{require(it.matches(Regex("[a-f0-9]{64}")))}
        }
        val projects=Store.load(ctx).projects
        val local=ExpenseStore.load(ctx).flatMap{(week,rows)->rows.map{Local(week,it)}}
        val canonical=local.filter{TeamReceiptCorrection.isPortalSource(it.row.id)}.groupBy{it.row.id.removePrefix("team_")}
        val legacy=local.filter{it.row.id.startsWith("team_")&&!TeamReceiptCorrection.isPortalSource(it.row.id)}
        val findings=mutableListOf<Finding>()
        for(r in remote){
            val id=r.getString("id")
            val candidates=canonical[id].orEmpty()
            val l=candidates.singleOrNull()
            val status=r.getString("status")
            val remoteSummary=remoteText(r)
            fun add(kind:Kind,detail:String){
                findings.add(Finding(id,kind,l?.let(::localText),remoteSummary,detail))
            }
            when {
                candidates.size>1 -> add(Kind.DUPLICATE,"${candidates.size} yerel satır aynı kaynak kimliğine sahip.")
                r.getBoolean("correctionPending") -> add(Kind.PENDING,"İşlem tamamlanmadan karşılaştırma sonucu kesin kabul edilemez.")
                status=="cancelled" -> {
                    if(l!=null)add(Kind.CANCELLED_LOCAL,"Portal iptali eski yedekteki gideri otomatik silmez.")
                    else add(Kind.CANCELLED,"Aktif gider beklenmiyor.")
                }
                l==null&&status=="imported" -> add(Kind.MISSING_LOCAL,"Portal daha önce aktarılmış gösteriyor; yedekte fiş yok.")
                l==null -> add(Kind.WAITING,"Henüz telefon gideri beklenmeyebilir.")
                status !in setOf("approved","imported")||!r.getBoolean("confirmed") ->
                    add(Kind.DIFFERENT,"Portal fişinin onayı veya aktarım durumu uyuşmuyor.")
                else -> {
                    val problems=mutableListOf<String>()
                    val row=l.row
                    val date=runCatching{TeamImport.date(row.receiptDate)}.getOrNull()
                    if(date==null||r.nullString("receiptDate")!=row.receiptDate||
                        TeamImport.weekKey(date)!=l.week||date.dayOfWeek.value-1!=row.day)problems.add("Tarih / hafta / gün")
                    val localCents=cents(row.amount)
                    val remoteCents=if(r.isNull("amountCents"))null else r.getLong("amountCents")
                    if(localCents==null||remoteCents==null||localCents!=remoteCents)problems.add("Tutar")
                    if(row.category!=r.getString("category"))problems.add("Kategori")
                    val project=projects.singleOrNull{TeamProjectKeys.label(it)==row.project}
                    val binding=r.optJSONObject("binding")?.let{TeamProjectKeys.parse(org.json.JSONArray().put(it)).single()}
                    if(project==null||binding==null||binding.projectId!=r.nullString("projectId")||
                        !binding.key.matches(Regex("[a-f0-9]{64}"))||!TeamProjectKeys.matches(project,binding))problems.add("Proje bağlantısı")
                    val expectedHash=r.nullString("photoSha256")
                    if(expectedHash==null||!r.getBoolean("originalAvailable")||hash(ctx,row.image)!=expectedHash)
                        problems.add("Fotoğraf / orijinal")
                    if(problems.isEmpty())add(Kind.MATCH,"Kaynak, proje, tutar, tarih, kategori ve fotoğraf özeti aynı.")
                    else add(Kind.DIFFERENT,problems.joinToString(", "))
                }
            }
        }
        val known=ids.toSet()
        for((id,locals) in canonical.filterKeys{it !in known}){
            findings.add(Finding(id,if(locals.size>1)Kind.DUPLICATE else Kind.MISSING_REMOTE,
                locals.joinToString(" / ",transform=::localText),null,"Tam portal listesinde bu kaynak yok; kayıt silinmedi."))
        }
        for(l in legacy)findings.add(Finding(l.row.id,Kind.LEGACY,localText(l),null,"Eski kaynak biçimi; otomatik eşleştirme yapılmadı."))
        Report(findings.sortedWith(compareBy<Finding>({!it.kind.issue},{it.kind.ordinal},{it.id})),
            local.count{!it.row.id.startsWith("team_")},TeamReceiptCorrection.pending(ctx))
    }
}
