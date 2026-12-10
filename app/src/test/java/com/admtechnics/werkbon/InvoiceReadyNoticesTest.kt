package com.admtechnics.werkbon

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class InvoiceReadyNoticesTest{
    private val customer=Customer("Synthetic direct",btw="BE0000000001",rate=40.0,agreements=emptyList(),proformaRequired=false)
    private val project=Project("TEST-A","Site A",customer.name)
    private val label=TeamProjectKeys.label(project)
    private val state=Store.defaults().copy(customers=listOf(customer),projects=listOf(project),proformas=emptyList(),invoiceDrafts=emptyList())
    private val rows=listOf(WorkEntry(0,label,"Synthetic worker",420,45,945))
    private val mail=BestellingInbox.Snapshot()
    private val now=Instant.parse("2026-12-10T09:00:00Z")
    @Test fun directDraftNotifiesOnlyAfterWeekEndsAndOnlyWhileItMatches(){
        val p=WeeklyFinance.plan(state,2026,49,rows,emptyList())
        val current=WeeklyFinance.plan(state,2026,50,rows,emptyList())
        val saved=WeeklyInvoiceDrafts.preparePeriod(WeeklyInvoiceDrafts.preparePeriod(state,p,mail),current,mail)
        assertEquals(2,saved.invoiceDrafts.size)
        val keys=InvoiceReadyNotices.keys(saved,listOf(p,current),mail,now)
        assertEquals(listOf(p.sources.single().key),keys)
        val changed=WeeklyFinance.plan(saved,2026,49,rows.map{it.copy(end=1005)},emptyList())
        assertTrue(InvoiceReadyNotices.keys(saved,listOf(changed,current),mail,now).isEmpty())
        val removed=saved.copy(invoiceDrafts=emptyList())
        assertTrue(InvoiceReadyNotices.keys(removed,listOf(p,current),mail,now).isEmpty())
    }
    @Test fun optOutSuppressesNoticeWithoutDeletingDraft(){
        val quiet=state.copy(customers=listOf(customer.copy(workflow=CustomerWorkflow(whatsappUpdates=false))))
        val p=WeeklyFinance.plan(quiet,2026,49,rows,emptyList())
        val saved=WeeklyInvoiceDrafts.preparePeriod(quiet,p,mail)
        assertEquals(1,saved.invoiceDrafts.size)
        assertTrue(InvoiceReadyNotices.keys(saved,listOf(p),mail,now).isEmpty())
    }
}
