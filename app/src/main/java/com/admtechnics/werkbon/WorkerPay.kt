package com.admtechnics.werkbon

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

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
    /** Saving present pay supersedes speculative future schedules, not historical pay. */
    fun discardFuture(worker:Worker,today:LocalDate):Worker =
        terms(worker).filter{LocalDate.parse(it.start)>today}.fold(worker){current,term->
            cancelScheduled(current,term,today)
        }

    /** Backfill legacy owner dates only when no earlier dated pay exists.
     * Do not apply a future-only salary plan to historical work.
     */
    fun contributionTerm(worker:Worker,date:LocalDate,asOf:LocalDate=LocalDate.now()):WorkerPayTerm? =
        at(worker,date) ?: terms(worker).firstOrNull()?.takeIf{
            it.kind==WorkerPayKind.OWNER && !worker.profile.ownerPayStartsHere && LocalDate.parse(it.start)<=asOf
        }

    fun contributionKind(worker:Worker,date:LocalDate,asOf:LocalDate=LocalDate.now()):WorkerPayKind =
        if(kind(worker,asOf)==WorkerPayKind.OFFICE) WorkerPayKind.OFFICE
        else contributionTerm(worker,date,asOf)?.kind?:WorkerPayKind.HOURLY

    fun contributionDaily(worker:Worker,date:LocalDate,asOf:LocalDate=LocalDate.now()):Double =
        if(contributionKind(worker,date,asOf)==WorkerPayKind.OWNER)
            (contributionTerm(worker,date,asOf)?.monthly?:0.0)*12.0/261.0 else 0.0

    fun activeOwnerConflict(others:List<Worker>,date:LocalDate):Boolean =
        others.any{it.profile.active&&kind(it,date)==WorkerPayKind.OWNER}

    /** A role change is dated. Archived staff never block the current owner.
     * End an archived owner's fixed deduction on the day a new owner takes over;
     * retain every previous dated term and same-day correction in the pay audit.
     * A new identity must not backfill salary days belonging to the former owner.
     */
    fun updateCurrentWorker(workers:List<Worker>,updated:Worker,today:LocalDate):List<Worker>{
        val previous=workers.singleOrNull{it.name==updated.name}
        require(workers.count{it.name==updated.name}<=1)
        val others=workers.filterNot{it.name==updated.name}
        val owner=updated.profile.active&&kind(updated,today)==WorkerPayKind.OWNER
        if(owner)require(!activeOwnerConflict(others,today)){"Aynı dönemde yalnız bir aktif firma sahibi tanımlayın."}
        val takingOver=owner&&(previous==null||!previous.profile.active||kind(previous,today)!=WorkerPayKind.OWNER)
        val former=if(takingOver)others.filter{!it.profile.active&&terms(it).any{t->t.kind==WorkerPayKind.OWNER}} else emptyList()
        val current=if(former.isNotEmpty()&&previous?.payTerms.orEmpty().none{it.kind==WorkerPayKind.OWNER})
            updated.copy(profile=updated.profile.copy(ownerPayStartsHere=true)) else updated
        val revised=workers.map{w->
            when{
                w.name==current.name->current
                w in former&&(contributionDaily(w,today)>0.0||terms(w).any{it.kind==WorkerPayKind.OWNER&&it.start>today.toString()&&it.monthly>0}) -> {
                    val clean=discardFuture(w,today)
                    val stopped=WorkerPayTerm(today.toString(),WorkerPayKind.OWNER)
                    val same=terms(clean).singleOrNull{it.start==stopped.start}
                    if(same==null)append(clean,stopped) else correct(clean,same,stopped)
                }
                else->w
            }
        }
        return if(previous==null)revised+current else revised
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
    fun ownerDaily(worker:Worker,date:LocalDate):Double =
        at(worker,date)?.takeIf{it.kind==WorkerPayKind.OWNER}?.monthly?.let{it*12.0/261.0}?:0.0
}

internal data class AdmPayLine(val name:String,val hours:Double,val revenue:Double?,val hourly:Double?,val fixed:Double,val role:WorkerPayKind?)
internal data class AdmPeriodFinance(val hours:Double,val revenue:Double,val hourly:Double,val fixed:Double,
    val missingProjects:List<String>,val missingWorkers:List<String>,val lines:List<AdmPayLine>){
    val contribution get()=revenue-hourly
    val left get()=contribution-fixed
    val complete get()=missingProjects.isEmpty()&&missingWorkers.isEmpty()
}
private fun personForWork(state:AppState,name:String):Worker? =
    state.workers.singleOrNull { it.name.trim().equals(name.trim(),true) }

internal fun contributionWork(state:AppState,work:List<ReportWork>):List<ReportWork> =
    work.filter { row -> personForWork(state,row.entry.worker)?.let{WorkerPay.contributionKind(it,row.date)}!=WorkerPayKind.OFFICE }

internal fun contributionRevenue(state:AppState,work:List<ReportWork>):Double =
    contributionWork(state,work).sumOf { row ->
        val rate=customerForProject(state,row.entry.project)?.let{billingRate(it,row.year)}
        row.entry.netMinutes()/60.0*(rate?.takeIf{it.isFinite()&&it>=0.0}?:0.0)
    }

internal fun datedWorkforceCosts(state:AppState,work:List<ReportWork>):WorkforceCosts {
    val lines=contributionWork(state,work).groupBy{it.entry.worker}.map{(name,rows)->
        val person=personForWork(state,name)
        val rates=rows.map{row->person?.let{w->
            if(WorkerPay.contributionKind(w,row.date).hourly)WorkerPay.hourly(w,row.date) else 0.0
        }}
        val hours=rows.sumOf{it.entry.netMinutes()}/60.0
        val amount=if(rates.any{it==null})null else rows.indices.sumOf{i->rows[i].entry.netMinutes()/60.0*rates[i]!!}
        WorkerCostLine(name,hours,rates.filterNotNull().distinct().singleOrNull(),amount)
    }
    return WorkforceCosts(lines.sumOf{it.amount?:0.0},lines,lines.filter{it.amount==null}.map{it.name})
}
internal fun periodFinance(state:AppState,work:List<ReportWork>,first:LocalDate,last:LocalDate):AdmPeriodFinance{
    require(last>=first&&work.all{it.date>=first&&it.date<=last})
    val included=contributionWork(state,work)
    val dates=included.filter{it.entry.netMinutes()>0}.map{it.date}.distinct()
    val fixedByWorker=state.workers.associateWith{worker->dates.sumOf{WorkerPay.contributionDaily(worker,it)}}
    val costs=datedWorkforceCosts(state,included)
    val names=(included.map{it.entry.worker}+fixedByWorker.filterValues{it>0}.keys.map{it.name}).distinct()
    val lines=names.map{name->
        val rows=included.filter{it.entry.worker==name}
        val person=personForWork(state,name)
        val cost=costs.lines.singleOrNull{it.name==name}
        AdmPayLine(name,rows.sumOf{it.entry.netMinutes()}/60.0,contributionRevenue(state,rows).takeIf{reportMissing(state,rows).isEmpty()},
            if(rows.isEmpty())0.0 else cost?.amount,person?.let{fixedByWorker[it]}?:0.0,
            person?.let{WorkerPay.contributionKind(it,last)})
    }
    return AdmPeriodFinance(work.sumOf{it.entry.netMinutes()}/60.0,contributionRevenue(state,included),costs.total,
        fixedByWorker.values.sum(),reportMissing(state,included),costs.missingWorkers,lines)
}

/** Current settings registry drives selectors; historical ledger names remain in reports. */
internal fun currentWorkerNames(state:AppState):List<String> =
    state.workers.filter{it.profile.active}.map{it.name}.distinct()

internal data class WorkerPayDisplay(val role:WorkerPayKind?,val rate:Double?,val amount:Double?){
    val description:String get()=when(role){
        WorkerPayKind.OWNER->"Sabit maaş karşılığı"
        WorkerPayKind.OFFICE->"Kazanç hesabı dışında"
        else->rate?.let{money(it)+" / saat"}?:"Çalışan ücreti bulunamadı"
    }
}

internal fun workerPayDisplay(state:AppState,name:String,costs:WorkforceCosts,finance:AdmPeriodFinance,last:LocalDate):WorkerPayDisplay{
    val person=state.workers.singleOrNull{it.name==name}
    val line=finance.lines.singleOrNull{it.name==name}
    val role=person?.let{WorkerPay.contributionKind(it,last)}
    val hourly=costs.lines.singleOrNull{it.name==name}
    return when(role){
        WorkerPayKind.OWNER->WorkerPayDisplay(role,null,line?.fixed?:0.0)
        WorkerPayKind.OFFICE->WorkerPayDisplay(role,null,null)
        else->WorkerPayDisplay(role,hourly?.rate?:if(hourly==null)person?.let{WorkerPay.hourly(it,last)} else null,
            if(hourly==null&&person!=null)0.0 else hourly?.amount)
    }
}


/** Allocate the existing once-per-day fixed salary proportionally across field projects.
 * This is a reporting allocation only, not a payment or a change to the period calculation. */
internal fun projectFixedSalaryShares(state:AppState,allWork:List<ReportWork>,projectWork:List<ReportWork>):Map<String,Double>{
    val whole=contributionWork(state,allWork).groupBy{it.date}.mapValues{(_,rows)->rows.sumOf{it.entry.netMinutes().coerceAtLeast(0)}}
    val part=contributionWork(state,projectWork).groupBy{it.date}.mapValues{(_,rows)->rows.sumOf{it.entry.netMinutes().coerceAtLeast(0)}}
    return state.workers.associate{worker->
        worker.name to part.entries.sumOf{(date,minutes)->
            val total=whole[date]?:0
            if(total<=0||minutes<=0)0.0 else WorkerPay.contributionDaily(worker,date)*minutes.toDouble()/total
        }
    }.filterValues{it>0}
}
