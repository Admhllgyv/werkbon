package com.admtechnics.werkbon

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

enum class WorkerPayKind(val label:String,val hourly:Boolean,val field:Boolean){
    HOURLY("Saatlik çalışan",true,true),SUBCONTRACTOR("Taşeron",true,true),
    OWNER("Firma sahibi",false,true),OFFICE("Sabit maaşlı · Ofis",false,false)
}
/** A dated change, not a rewrite of the old rate. Salary activation is independent of person activity. */
data class WorkerPayTerm(val start:String,val kind:WorkerPayKind,val hourlyRate:Double=0.0,
    val salaryEnabled:Boolean=false,val salary:Double=0.0,val extra:Double=0.0,val meal:Double=0.0){
    init{
        require(LocalDate.parse(start).year in 1900..2100)
        require(listOf(hourlyRate,salary,extra,meal).all{it.isFinite()&&it in 0.0..1_000_000.0})
        require(if(kind.hourly)!salaryEnabled&&salary==0.0&&extra==0.0&&meal==0.0 else hourlyRate==0.0)
    }
    val monthly get()=if(!kind.hourly&&salaryEnabled)salary+extra+meal else 0.0
}
data class WorkerPayRevision(val previous:WorkerPayTerm,val action:String,val changedAt:String){
    init{require(action in listOf("CORRECTED","CANCELLED_SCHEDULE"));java.time.Instant.parse(changedAt)}
}
internal object WorkerPay {
    fun terms(worker:Worker):List<WorkerPayTerm>{
        val sorted=worker.payTerms.sortedBy{it.start}
        require(sorted.size<=1000&&sorted.map{it.start}.distinct().size==sorted.size)
        return sorted
    }
    fun at(worker:Worker,date:LocalDate):WorkerPayTerm?=terms(worker).lastOrNull{it.start<=date.toString()}
    fun hourly(worker:Worker,date:LocalDate):Double?{
        val value=at(worker,date)?.hourlyRate?:worker.rate
        return value.takeIf{it.isFinite()&&it>=0.0}
    }
    fun kind(worker:Worker,date:LocalDate)=at(worker,date)?.kind?:WorkerPayKind.HOURLY
    fun append(worker:Worker,term:WorkerPayTerm):Worker{
        val old=terms(worker)
        require(old.size<1000){"Ücret geçmişi dolu; destek gerekli."}
        require(old.none{it.start==term.start}){"Bu tarihte bir ücret kaydı var. Farklı bir başlangıç tarihi seçin; geçmiş silinmez."}
        return worker.copy(payTerms=(old+term).sortedBy{it.start})
    }
    fun correct(worker:Worker,expected:WorkerPayTerm,replacement:WorkerPayTerm,stamp:String=java.time.Instant.now().toString()):Worker{
        require(expected.start==replacement.start&&terms(worker).singleOrNull{it.start==expected.start}==expected){"Ücret kaydı değişmiş; yeniden açın."}
        if(expected==replacement)return worker
        require(worker.payRevisions.size<5000){"Ücret değişiklik geçmişi dolu; destek gerekli."}
        return worker.copy(payTerms=terms(worker).map{if(it.start==expected.start)replacement else it},
            payRevisions=worker.payRevisions+WorkerPayRevision(expected,"CORRECTED",stamp))
    }
    fun cancelScheduled(worker:Worker,expected:WorkerPayTerm,today:LocalDate,stamp:String=java.time.Instant.now().toString()):Worker{
        require(LocalDate.parse(expected.start)>today&&terms(worker).singleOrNull{it.start==expected.start}==expected){"Yalnız henüz başlamamış planlanan kayıt kaldırılabilir."}
        require(worker.payRevisions.size<5000)
        return worker.copy(payTerms=terms(worker).filterNot{it.start==expected.start},payRevisions=worker.payRevisions+WorkerPayRevision(expected,"CANCELLED_SCHEDULE",stamp))
    }
    private fun encodeTerm(t:WorkerPayTerm)=JSONObject().put("start",t.start).put("kind",t.kind.name)
        .put("hourlyRate",t.hourlyRate).put("salaryEnabled",t.salaryEnabled).put("salary",t.salary).put("extra",t.extra).put("meal",t.meal)
    private fun decodeTerm(t:JSONObject)=WorkerPayTerm(t.getString("start"),WorkerPayKind.valueOf(t.getString("kind")),t.getDouble("hourlyRate"),
        t.getBoolean("salaryEnabled"),t.getDouble("salary"),t.getDouble("extra"),t.getDouble("meal"))
    fun encode(worker:Worker)=JSONArray(terms(worker).map(::encodeTerm))
    fun decode(row:JSONObject):List<WorkerPayTerm>{
        if(!row.has("payTerms"))return emptyList()
        val a=row.getJSONArray("payTerms");require(a.length()<=1000)
        val rows=(0 until a.length()).map{i->decodeTerm(a.getJSONObject(i))}
        require(rows.map{it.start}.distinct().size==rows.size)
        return rows.sortedBy{it.start}
    }
    fun encodeRevisions(worker:Worker)=JSONArray(worker.payRevisions.map{r->JSONObject().put("previous",encodeTerm(r.previous)).put("action",r.action).put("changedAt",r.changedAt)})
    fun decodeRevisions(row:JSONObject):List<WorkerPayRevision>{
        if(!row.has("payRevisions"))return emptyList()
        val a=row.getJSONArray("payRevisions");require(a.length()<=5000)
        return (0 until a.length()).map{i->val r=a.getJSONObject(i);WorkerPayRevision(decodeTerm(r.getJSONObject("previous")),r.getString("action"),r.getString("changedAt"))}
    }
    /** Approved HTML: full week monthly*12/52; monthly by actual days; do not round per day. */
    fun fixed(worker:Worker,first:LocalDate,last:LocalDate,monthly:Boolean):Double{
        require(last>=first&&ChronoUnit.DAYS.between(first,last)<=31)
        if(monthly)require(first==YearMonth.from(first).atDay(1)&&last==YearMonth.from(first).atEndOfMonth())
        else require(ChronoUnit.DAYS.between(first,last)==6L)
        val days=ChronoUnit.DAYS.between(first,last).toInt()+1
        val history=terms(worker)
        return (0 until days).sumOf{i->
            val term=history.lastOrNull{it.start<=first.plusDays(i.toLong()).toString()}
            val amount=term?.monthly?:0.0
            if(monthly)amount/days else amount*12.0/52.0/7.0
        }
    }
}

internal data class AdmPayLine(val name:String,val hours:Double,val revenue:Double?,val hourly:Double?,val fixed:Double,val role:WorkerPayKind?)
internal data class AdmPeriodFinance(val hours:Double,val revenue:Double,val hourly:Double,val fixed:Double,
    val missingProjects:List<String>,val missingWorkers:List<String>,val lines:List<AdmPayLine>){
    val contribution get()=revenue-hourly
    val left get()=contribution-fixed
    val complete get()=missingProjects.isEmpty()&&missingWorkers.isEmpty()
}
internal fun datedWorkforceCosts(state:AppState,work:List<ReportWork>):WorkforceCosts {
    val lines=work.groupBy{it.entry.worker}.map{(name,rows)->
        val person=state.workers.singleOrNull{it.name.trim().equals(name.trim(),true)}
        val rates=rows.map{person?.let{w->WorkerPay.hourly(w,it.date)}}
        val hours=rows.sumOf{it.entry.hours()}
        val amount=if(rates.any{it==null})null else rows.indices.sumOf{i->rows[i].entry.hours()*rates[i]!!}
        WorkerCostLine(name,hours,rates.filterNotNull().distinct().singleOrNull(),amount)
    }
    return WorkforceCosts(lines.sumOf{it.amount?:0.0},lines,lines.filter{it.amount==null}.map{it.name})
}
internal fun periodFinance(state:AppState,work:List<ReportWork>,first:LocalDate,last:LocalDate,monthly:Boolean):AdmPeriodFinance{
    require(work.all{it.date>=first&&it.date<=last})
    val costs=datedWorkforceCosts(state,work)
    val missing=reportMissing(state,work)
    val names=(work.map{it.entry.worker}+state.workers.filter{WorkerPay.fixed(it,first,last,monthly)>0}.map{it.name}).distinct()
    val fixed=state.workers.sumOf{WorkerPay.fixed(it,first,last,monthly)}
    val lines=names.map{name->
        val rows=work.filter{it.entry.worker==name}
        val person=state.workers.singleOrNull{it.name.trim().equals(name.trim(),true)}
        val cost=costs.lines.singleOrNull{it.name==name}
        AdmPayLine(name,rows.sumOf{it.entry.hours()},reportAmount(state,rows).takeIf{reportMissing(state,rows).isEmpty()},
            if(rows.isEmpty())0.0 else cost?.amount,person?.let{WorkerPay.fixed(it,first,last,monthly)}?:0.0,
            person?.let{WorkerPay.kind(it,last)})
    }
    return AdmPeriodFinance(work.sumOf{it.entry.hours()},reportAmount(state,work),costs.total,fixed,missing,costs.missingWorkers,lines)
}
