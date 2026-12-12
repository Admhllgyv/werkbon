package com.admtechnics.werkbon

import android.content.Context
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.UUID
import kotlin.math.abs

/** Preparation only; no invoice number is reserved and no external action is authorized. */
internal object WeeklyInvoiceDrafts {
    data class Offer(val source:WeeklyFinance.Source,val origin:InvoiceDraftOrigin,val match:BestellingMailMatch?){
        val reference get()=match?.candidate?.order?.reference.orEmpty()
        fun create()=InvoiceDraft(UUID.randomUUID().toString(),source.label,source.year,source.week,
            reference,"",null,0.0,false,origin)
    }
    fun offers(state:AppState,plan:WeeklyFinance.Plan,mail:BestellingInbox.Snapshot,
        reviewed:List<BestellingMailMatch> = BestellingInbox.reviewMatches(state,mail)):List<Offer>{
        val matches=reviewed.filter{it.ready}
        return plan.sources.mapNotNull{source->
            val customer=source.customer
            val vat=WeeklyFinance.vatId(customer)
            // Proforma creation and the customer's Bestellung requirement are independent.
            val p=if(customer.proformaRequired){
                val related=state.visibleProformas.filter{WeeklyFinance.samePeriod(state,it,source)}
                val record=related.singleOrNull()?:return@mapNotNull null
                if(record.testArchived||record.invoiceNumber.isNotBlank()||!requiresProforma(state,record)||
                    !proformaMatchesCustomer(record,customer)||abs(record.subtotal-source.subtotal)>=.005||
                    (record.autoSource.isNotBlank()&&record.autoFingerprint!=source.fingerprint))return@mapNotNull null
                record
            }else null
            val match=if(!customer.workflow.bestellingRequired)null
            else if(!customer.proformaRequired)BestellingInbox.directOrder(state,mail,source)?:return@mapNotNull null
            else {
                val required=p?:return@mapNotNull null
                if(required.customerVat.isBlank()||
                    (!required.exported&&required.reference.isBlank()&&required.autoSource.isBlank()))return@mapNotNull null
                matches.singleOrNull{m->m.proforma==required&&m.candidate.order?.let{order->
                    order.week==source.week&&(order.year==null||order.year==source.year)&&
                        abs(order.amount-source.subtotal)<.005
                }==true}?:return@mapNotNull null
            }
            val approval=match?.let{m->
                val p=m.proforma
                if(p!=null)WeeklyFinance.digest(p.id,p.pdfId,p.autoFingerprint,p.subtotal,p.customerVat,m.candidate.order,m.candidate.pdfSha256)
                else WeeklyFinance.digest(source.key,source.fingerprint,vat,m.candidate.order,m.candidate.pdfSha256)
            }.orEmpty()
            Offer(source,InvoiceDraftOrigin(source.key,source.fingerprint,vat,source.subtotal,approval),match)
        }
    }
    fun pendingOrders(state:AppState,plan:WeeklyFinance.Plan,mail:BestellingInbox.Snapshot,
        reviewed:List<BestellingMailMatch> = BestellingInbox.reviewMatches(state,mail)):List<PendingBestelling>{
        val sources=plan.sources.filter{it.customer.workflow.bestellingRequired&&!fullyInvoiced(state,it)}
        val eligible=sources.filter{BillitManager.duplicateWork(state,it.label,it.year,it.week)==null}
        val ready=offers(state,WeeklyFinance.Plan(eligible,emptyList()),mail,reviewed).map{it.source.key}.toSet()
        return sources.filter{it.key !in ready}.map{source->
            val keys=WeeklyFinance.keys(state,source).map{WeeklyFinance.digest(it,WeeklyFinance.vatId(source.customer))}
            val key=WeeklyFinance.digest(source.key,WeeklyFinance.vatId(source.customer))
            PendingBestelling(source,key,keys.toSet(),state.bestellingDecisions[key]
                ?:keys.firstNotNullOfOrNull(state.bestellingDecisions::get)?:BestellingDecision(false,""))
        }
    }

    private fun fullyInvoiced(state:AppState,source:WeeklyFinance.Source):Boolean {
        val vat=WeeklyFinance.vatId(source.customer)
        return state.sentInvoices.any{invoice->
            if(invoice.environment!=InvoiceEnvironment.PRODUCTION||invoice.testArchived||invoice.billitOrderId<=0||
                invoice.workYear!=source.year||invoice.workWeek!=source.week||
                !invoice.workCustomerVat.equals(vat,true)||resolveProject(state,invoice.projectName)!=source.project)
                return@any false
            val subtotal=invoice.workSubtotal
            if(subtotal!=null)return@any abs(subtotal-source.subtotal)<.005
            // Older verified invoices can be recovered from their exact, tax-confirmed linked proforma.
            state.proformas.singleOrNull{p->p.invoiceNumber==invoice.invoiceNumber&&sameInvoiceSource(state,p,source)}?.let{p->
                val rate=p.vatRate?:return@let false
                abs(p.subtotal-source.subtotal)<.005&&abs(r2(p.subtotal*(1+rate/100))-invoice.amount)<.005
            }==true
        }
    }

    private fun sameInvoiceSource(state:AppState,record:Proforma,source:WeeklyFinance.Source):Boolean =
        WeeklyFinance.samePeriod(state,record,source)&&!record.testArchived&&proformaMatchesCustomer(record,source.customer)

    fun changePending(state:AppState,row:PendingBestelling,note:String=row.decision.note,closed:Boolean=row.decision.closed):AppState{
        val next=BestellingDecision(closed,note.trim())
        val retained=state.bestellingDecisions-row.keys
        return state.copy(bestellingDecisions=if(!next.closed&&next.note.isBlank())retained else retained+(row.key to next))
    }

    fun samePeriod(state:AppState,draft:InvoiceDraft,source:WeeklyFinance.Source):Boolean =
        draft.year==source.year&&draft.week==source.week&&
            resolveProject(state,draft.project)==source.project
    fun reconcile(state:AppState,offers:List<Offer>):AppState{
        val drafts=state.invoiceDrafts.filterNot{draft->
            draft.origin!=null&&resolveProject(state,draft.project)?.let{project->
                val customer=customerForProject(state,draft.project)
                customer!=null&&WeeklyFinance.vatId(customer)==draft.origin.customerVat&&
                    BillitManager.duplicateWork(state,TeamProjectKeys.label(project),draft.year,draft.week)!=null
            }==true
        }.toMutableList()
        for(offer in offers){
            val related=drafts.filter{samePeriod(state,it,offer.source)}
            if(related.isEmpty()){
                if(WeeklyFinance.keys(state,offer.source).none{it in state.suppressedInvoiceDrafts})drafts.add(offer.create())
                continue
            }
            val prior=related.singleOrNull()?:continue
            val old=prior.origin?:continue
            if(old.customerVat!=offer.origin.customerVat||old.key !in WeeklyFinance.keys(state,offer.source)||prior.manualAmount!=null)continue
            if(old.approvalHash.isBlank()&&offer.origin.approvalHash.isBlank()&&old!=offer.origin){
                drafts[drafts.indexOf(prior)]=prior.copy(project=offer.source.label,origin=offer.origin)
            }
        }
        return if(drafts==state.invoiceDrafts)state else state.copy(invoiceDrafts=drafts)
    }
    fun currentOffer(state:AppState,draft:InvoiceDraft,offers:List<Offer>):Offer? {
        val origin=draft.origin?:return null
        return offers.singleOrNull{offer->
            offer.origin==origin&&samePeriod(state,draft,offer.source)&&draft.project==offer.source.label&&
                state.invoiceDrafts.count{samePeriod(state,it,offer.source)}==1&&
                (offer.match==null||draft.reference==offer.reference)&&draft.manualAmount==null
        }
    }
    fun remove(state:AppState,draft:InvoiceDraft):AppState{
        require(state.invoiceDrafts.singleOrNull{it.id==draft.id}==draft)
        val key=draft.origin?.key?:resolveProject(state,draft.project)?.let{
            WeeklyFinance.digest(draft.year,draft.week,it.code.trim().uppercase(java.util.Locale.ROOT))
        }
        return state.copy(invoiceDrafts=state.invoiceDrafts.filterNot{it.id==draft.id},
            suppressedInvoiceDrafts=(state.suppressedInvoiceDrafts+listOfNotNull(key)).distinct())
    }
    fun preparePeriod(state:AppState,plan:WeeklyFinance.Plan,mail:BestellingInbox.Snapshot):AppState{
        val reconciled=WeeklyFinance.reconcile(state,plan).state
        return reconcile(reconciled,offers(reconciled,plan,mail))
    }
    data class SourceData(val work:Map<String,List<WorkEntry>>,val expenses:Map<String,List<Expense>>){
        fun changedWeeks(previous:SourceData?):List<Pair<Int,Int>> =
            if(previous==null)emptyList()
            else (work.keys+expenses.keys+previous.work.keys+previous.expenses.keys).mapNotNull{key->
                if(work[key]==previous.work[key]&&expenses[key]==previous.expenses[key])return@mapNotNull null
                val parts=Regex("""^(\d{4})-W(\d{1,2})$""").matchEntire(key)?.groupValues?:return@mapNotNull null
                parts[1].toInt() to parts[2].toInt()
            }
    }
    fun readSourceData(ctx:Context)=SourceData(WeekStore.load(ctx),ExpenseStore.load(ctx))
    fun prepareForeground(ctx:Context,state:AppState,mail:BestellingInbox.Snapshot,today:LocalDate=LocalDate.now(),
        selectedPeriod:Pair<Int,Int>?=null, data:SourceData=readSourceData(ctx), previous:SourceData?=null):AppState{
        val (work,expenses)=data
        val periods=(data.changedWeeks(previous)+listOfNotNull(selectedPeriod)+listOf(today,today.minusWeeks(1)).map{it.get(IsoFields.WEEK_BASED_YEAR) to it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}+
            BestellingInbox.reviewMatches(state,mail).mapNotNull{it.proforma?.let{p->p.year to p.week}}+
            mail.candidates.mapNotNull{it.order?.let{order->order.year?.takeIf{it in 2000..2100&&
                order.week in 1..LocalDate.of(it,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}?.let{year->year to order.week}}}).distinct()
        var current=state
        for((year,week) in periods){
            if(year !in 1900..9999||week !in 1..LocalDate.of(year,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))continue
            val key=year.toString()+"-W"+week
            val plan=WeeklyFinance.plan(current,year,week,work[key].orEmpty(),expenses[key].orEmpty())
            current=preparePeriod(current,plan,mail)
        }
        return current
    }
}
