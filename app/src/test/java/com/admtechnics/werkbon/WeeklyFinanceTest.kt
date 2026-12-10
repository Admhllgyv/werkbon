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
        for(protected in listOf(initial.copy(exported=true),initial.copy(reference="TEST-ORDER"),initial.copy(invoiceNumber="TEST-INVOICE"),initial.copy(testArchived=true))){
            val s=state.copy(proformas=listOf(protected))
            val next=WeeklyFinance.reconcile(s,plan(s,changed))
            assertEquals(s,next.state)
            assertTrue(next.warnings.isNotEmpty())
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
    @Test fun historicalLabelsGroupSameProjectAndAllReceipts(){
        val old="TEST-A - Old site name"
        val mixed=listOf(rows[0],rows[0].copy(project=old,day=1))
        val costs=listOf(Expense("a",0,label,"Parking",10.0,""),Expense("b",1,old,"Parking",5.0,""))
        val p=WeeklyFinance.plan(state,2026,50,mixed,costs)
        assertTrue(p.warnings.isEmpty())
        val source=p.sources.single()
        assertEquals(label,source.label);assertEquals(16.0,source.hours,.001)
        assertEquals(15.0,source.expenses,.001);assertEquals(655.0,source.subtotal,.001)
        val s=WeeklyFinance.reconcile(state,p).state
        val chosen=WeeklyFinance.edit(s,s.proformas.single(),source,"",21.0)
        val changed=WeeklyFinance.plan(chosen,2026,50,mixed.map{it.copy(end=1005)},costs)
        val updated=WeeklyFinance.reconcile(chosen,changed).state.proformas.single()
        assertEquals(21.0,updated.vatRate!!,.001)
        assertEquals(735.0,updated.subtotal,.001)
        assertEquals("",updated.pdfId)
    }
    @Test fun ambiguousProjectOrChangedVatCannotCreateSecondDocument(){
        val s=WeeklyFinance.reconcile(state,plan()).state
        val changed=s.copy(customers=listOf(customer.copy(btw="BE0000000002"),direct))
        assertEquals(changed,WeeklyFinance.reconcile(changed,plan(changed)).state)
        val ambiguous=state.copy(projects=state.projects+project.copy(name="Different site"))
        assertTrue(plan(ambiguous).sources.none{it.label==label})
    }
}
