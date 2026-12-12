package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class WeeklyFinanceTest {
    private val customer=Customer("Synthetic approval",btw="BE0000000001",rate=40.0,agreements=emptyList())
    private val direct=Customer("Synthetic direct",btw="NL000000000B01",rate=30.0,proformaRequired=false,agreements=emptyList())
    private val project=Project("TEST-A","Site A",customer.name)
    private val other=Project("TEST-B","Site B",direct.name)
    private val label=TeamProjectKeys.label(project)
    private val state=Store.defaults().copy(customers=listOf(customer,direct),projects=listOf(project,other),proformas=emptyList())
    private val rows=listOf(WorkEntry(0,label,"Synthetic worker",420,45,945),WorkEntry(0,TeamProjectKeys.label(other),"Synthetic worker",420,45,945))
    private fun plan(s:AppState=state,work:List<WorkEntry> = rows)=WeeklyFinance.plan(s,2026,50,work,listOf(Expense("synthetic",0,label,"Parking",10.0,"")))
    @Test fun oldDuplicateCanBeCorrectedWithoutMixingCustomerRows(){
        val duplicate=other.copy(code=project.code)
        val legacy=state.copy(projects=listOf(project,duplicate))
        val oldDutch=TeamProjectKeys.label(duplicate)
        val work=listOf(rows.first(),rows.last().copy(project=oldDutch))
        assertTrue(plan(legacy,work).sources.isEmpty())
        val edited=editProject(legacy,project,project.copy(code="TEST-NEW"))
        val fixed=legacy.copy(projects=listOf(edited,duplicate))
        val repaired=plan(fixed,work)
        assertEquals(listOf(240.0,330.0),repaired.sources.map{it.subtotal}.sorted())
        assertEquals(customer,customerForProject(fixed,label))
        assertEquals(direct,customerForProject(fixed,oldDutch))
        assertNull(resolveProject(fixed,project.code))
        val invoice=SentInvoice("TEST-INV","10/12/2026",customer.name,label,330.0,workYear=2026,workWeek=50,
            workProjectCode=project.code,workCustomerVat=customer.btw)
        val invoiced=fixed.copy(sentInvoices=listOf(invoice))
        assertEquals(invoice,BillitManager.duplicateWork(invoiced,TeamProjectKeys.label(edited),2026,50))
        assertNull(BillitManager.duplicateWork(invoiced,oldDutch,2026,50))
        assertEquals(TeamProjectKeys.label(edited),repaired.sources.single{it.customer==customer}.label)
    }

    @Test fun refreshRestoresDeletedProformaAfterUniqueCodeChangeAndKeepsOriginals(){
        val prepared=WeeklyFinance.reconcile(state,plan()).state
        val draft=prepared.proformas.single()
        val removed=WeeklyFinance.delete(prepared,draft,plan().sources.single{it.project==project})
        val edited=editProject(state,project,project.copy(code="TEST-NEW"))
        val updated=removed.copy(projects=listOf(edited,other))
        val current=plan(updated)
        assertTrue(WeeklyFinance.reconcile(updated,current).state.proformas.isEmpty())
        val refreshed=WeeklyFinance.refresh(updated,current).state.proformas.single()
        assertEquals(330.0,refreshed.subtotal,.001)
        assertEquals(TeamProjectKeys.label(edited),refreshed.projectName)
        val original=draft.copy(exported=true,pdfId="original")
        val archived=updated.copy(proformas=listOf(original))
        val revised=WeeklyFinance.refresh(archived,current).state
        assertTrue(original in revised.proformas)
        assertEquals(1,revised.visibleProformas.size)
    }

    @Test fun pendingOrdersDoNotCountAProformaForADirectBillingCustomer(){
        val prepared=WeeklyFinance.reconcile(state,plan()).state
        assertTrue(WeeklyInvoiceDrafts.pendingOrders(prepared,plan(prepared),BestellingInbox.Snapshot()).isEmpty())
        val needsOrder=prepared.copy(customers=listOf(customer.copy(workflow=CustomerWorkflow(bestellingRequired=true)),direct))
        assertEquals(1,WeeklyInvoiceDrafts.pendingOrders(needsOrder,plan(needsOrder),BestellingInbox.Snapshot()).size)
    }

    @Test fun pendingUsesExactCompletedProductionAndRetainsManualDecision(){
        val needsOrder=state.copy(customers=listOf(customer.copy(workflow=CustomerWorkflow(bestellingRequired=true)),direct))
        fun pending(value:AppState)=WeeklyInvoiceDrafts.pendingOrders(value,
            WeeklyFinance.plan(value,2026,50,rows,emptyList(),includeInvoiceHistory=true),BestellingInbox.Snapshot())
        val initial=pending(needsOrder).single()
        val source=initial.source
        val production=SentInvoice("SYNTH-50","2026-12-10",source.customer.name,source.label,source.subtotal,
            workYear=2026,workWeek=50,workProjectCode=project.code,workCustomerVat=WeeklyFinance.vatId(source.customer),
            environment=InvoiceEnvironment.PRODUCTION,billitOrderId=100,workSubtotal=source.subtotal)
        assertTrue(pending(needsOrder.copy(sentInvoices=listOf(production))).isEmpty())
        assertTrue(pending(needsOrder.copy(sentInvoices=listOf(production.copy(localHidden=true)))).isEmpty())
        for(invoice in listOf(production.copy(environment=InvoiceEnvironment.SANDBOX),
            production.copy(workSubtotal=source.subtotal-10.0),production.copy(workCustomerVat="NL000000000B01"),
            production.copy(workYear=2025),production.copy(workWeek=49),production.copy(billitOrderId=0))){
            assertEquals(1,pending(needsOrder.copy(sentInvoices=listOf(invoice))).size)
        }
        val closed=WeeklyInvoiceDrafts.changePending(needsOrder,initial,"Synthetic note",closed=true)
        val closedRow=pending(closed).single()
        assertTrue(closedRow.decision.closed)
        assertEquals("Synthetic note",closedRow.decision.note)
        val reopened=WeeklyInvoiceDrafts.changePending(closed,closedRow,closed=false)
        assertFalse(pending(reopened).single().decision.closed)
        assertEquals(needsOrder.copy(bestellingDecisions=reopened.bestellingDecisions),reopened)
        val hidden=needsOrder.copy(sentInvoices=listOf(production.copy(localHidden=true)))
        assertTrue(hidden.visibleInvoices.isEmpty())
        assertNotNull(BillitManager.duplicateWork(hidden,source.label,2026,50))
    }

    @Test fun automaticDraftIsUniqueAndDirectCustomerNeverGetsProforma(){
        val next=WeeklyFinance.reconcile(state,plan()).state
        val draft=next.proformas.single()
        assertEquals(330.0,draft.subtotal,.001)
        assertNull(draft.vatRate)
        assertEquals(next,WeeklyFinance.reconcile(next,plan(next)).state)
        val changed=rows.map{if(it.project==label)it.copy(end=1005) else it}
        val prepared=next.copy(proformas=listOf(draft.copy(pdfId="old-original")))
        val updated=WeeklyFinance.reconcile(prepared,plan(prepared,changed)).state.proformas.single()
        assertEquals(draft.id,updated.id)
        assertEquals(370.0,updated.subtotal,.001)
        assertEquals("",updated.pdfId)
        assertNotEquals(draft.autoFingerprint,updated.autoFingerprint)
    }
    @Test fun exportedApprovedOrInvoicedAndArchivedRecordsAreNeverReplaced(){
        val initial=WeeklyFinance.reconcile(state,plan()).state.proformas.single()
        val changed=rows.map{if(it.project==label)it.copy(end=1005)else it}
        for(protected in listOf(initial.copy(reference="TEST-ORDER"),initial.copy(invoiceNumber="TEST-INVOICE"))){
            val s=state.copy(proformas=listOf(protected))
            val next=WeeklyFinance.reconcile(s,plan(s,changed))
            assertEquals(s,next.state)
            assertTrue(next.warnings.isNotEmpty())
        }
    }
    @Test fun archivedTestDoesNotBlockCurrentDraftAndAnExportedOriginalStaysInHistory(){
        val initial=WeeklyFinance.reconcile(state,plan()).state.proformas.single()
        val changed=rows.map{if(it.project==label)it.copy(end=1005)else it}
        for(original in listOf(initial.copy(testArchived=true),initial.copy(exported=true,pdfId="original"))){
            val old=state.copy(proformas=listOf(original))
            val fresh=WeeklyFinance.reconcile(old,plan(old,changed)).state
            assertEquals(original,fresh.proformas.first())
            val latest=fresh.visibleProformas.single()
            assertNotEquals(original.id,latest.id)
            assertEquals(370.0,latest.subtotal,.001)
            assertEquals("",latest.pdfId)
            assertEquals(fresh,WeeklyFinance.reconcile(fresh,plan(fresh,changed)).state)
        }
    }

    @Test fun deletionIsDurableUntilExplicitRefreshAndVatIsAnExplicitChoice(){
        val p=plan()
        val s=WeeklyFinance.reconcile(state,p).state
        val record=s.proformas.single()
        val source=p.sources.single{it.label==label}
        val edited=WeeklyFinance.edit(s,record,source,"Synthetic note",21.0)
        assertEquals(21.0,edited.proformas.single().vatRate!!,.001)
        val removed=WeeklyFinance.delete(edited,edited.proformas.single(),source)
        assertTrue(removed.proformas.isEmpty())
        assertEquals(removed,WeeklyFinance.reconcile(removed,p).state)
        val restored=WeeklyFinance.refresh(removed,p).state
        assertEquals(1,restored.proformas.size)
        assertNotEquals(record.id,restored.proformas.single().id)
    }
    @Test fun uniqueProjectCodeGroupsRenamedWorkAndReceiptsWithoutChangingStoredLabels(){
        val oldLabel="TEST-A - Old site name"
        val originalRows=listOf(rows.first(),rows.first().copy(day=1,project=oldLabel),rows.last())
        val costs=listOf(Expense("a",0,label,"Parking",10.0,""),Expense("b",1,oldLabel,"Parking",15.0,""))
        val planned=WeeklyFinance.plan(state,2026,50,originalRows,costs)
        assertTrue(planned.warnings.isEmpty())
        val source=planned.sources.single{it.label==label}
        assertEquals(16.0,source.hours,.001)
        assertEquals(25.0,source.expenses,.001)
        assertEquals(665.0,source.subtotal,.001)
        val next=WeeklyFinance.reconcile(state,planned).state
        assertEquals(1,next.proformas.size)
        assertNotNull(WeeklyFinance.sourceFor(next,planned,next.proformas.single()))
        assertEquals(oldLabel,originalRows[1].project)
        assertEquals(oldLabel,costs[1].project)
        val ambiguous=state.copy(projects=state.projects+project.copy(name="Different site",customerName=direct.name))
        assertTrue(WeeklyFinance.plan(ambiguous,2026,50,originalRows,costs).sources.none{it.project.code==project.code})
    }
    @Test fun aChangedCustomerCanBeExplicitlyRepairedOnlyForAnUnsentUniqueDraft(){
        val initial=WeeklyFinance.reconcile(state,plan()).state
        val old=initial.proformas.single().copy(pdfId="old-original",vatRate=21.0)
        val changed=initial.copy(customers=listOf(customer.copy(btw="BE0000000002"),direct),proformas=listOf(old))
        val current=plan(changed)
        assertNull(WeeklyFinance.sourceFor(changed,current,old))
        val source=WeeklyFinance.sourceForEdit(changed,current,old)!!
        assertThrows(IllegalArgumentException::class.java){WeeklyFinance.edit(changed,old,source,"",0.0)}
        val repaired=WeeklyFinance.edit(changed,old,source,"",0.0,rebindCustomer=true)
        val saved=repaired.proformas.single()
        assertEquals(old.id,saved.id);assertEquals("BE0000000002",saved.customerVat)
        assertEquals("",saved.pdfId);assertEquals(330.0,saved.subtotal,.001)
        for(locked in listOf(old.copy(exported=true),old.copy(reference="TEST-ORDER"),old.copy(invoiceNumber="TEST-INV"))){
            assertNull(WeeklyFinance.sourceForEdit(changed.copy(proformas=listOf(locked)),current,locked))
        }
        assertNull(WeeklyFinance.sourceForEdit(changed.copy(proformas=listOf(old,old.copy(id="other"))),current,old))
    }
    @Test fun explicitSameProjectVatTemplateIsRetainedButNeverGuessed(){
        val prior=plan().sources.single{it.label==label}.proforma(vat=21.0).copy(year=2026,week=49,exported=true)
        val history=state.copy(proformas=listOf(prior))
        val next=WeeklyFinance.reconcile(history,plan(history)).state
        val draft=next.proformas.single{it.week==50}
        assertEquals(21.0,draft.vatRate!!,.001)
        val changed=rows.map{if(it.project==label)it.copy(end=1005) else it}
        assertEquals(21.0,WeeklyFinance.reconcile(next,plan(next,changed)).state.proformas.single{it.week==50}.vatRate!!,.001)
        val conflicting=history.copy(proformas=listOf(prior,prior.copy(id="different",week=48,vatRate=9.0)))
        assertNull(WeeklyFinance.reconcile(conflicting,plan(conflicting)).state.proformas.single{it.week==50}.vatRate)
    }
    @Test fun ambiguousProjectOrChangedVatCannotCreateSecondDocument(){
        val s=WeeklyFinance.reconcile(state,plan()).state
        val changed=s.copy(customers=listOf(customer.copy(btw="BE0000000002"),direct))
        assertEquals(changed,WeeklyFinance.reconcile(changed,plan(changed)).state)
        val ambiguous=state.copy(projects=state.projects+project.copy(name="Different site"))
        assertTrue(plan(ambiguous).sources.none{it.label==label})
    }
}
