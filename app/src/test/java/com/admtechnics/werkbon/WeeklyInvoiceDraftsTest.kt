package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class WeeklyInvoiceDraftsTest{
    private val customer=Customer("Synthetic direct",btw="BE0000000001",rate=40.0,agreements=emptyList(),proformaRequired=false)
    private val project=Project("TEST-A","Site A",customer.name)
    private val label=TeamProjectKeys.label(project)
    private val state=Store.defaults().copy(customers=listOf(customer),projects=listOf(project),proformas=emptyList(),invoiceDrafts=emptyList())
    private val rows=listOf(WorkEntry(0,label,"Synthetic worker",420,45,945))
    private fun plan(s:AppState=state,work:List<WorkEntry> = rows)=WeeklyFinance.plan(s,2026,50,work,emptyList())
    private fun direct(s:AppState=state,work:List<WorkEntry> = rows)=WeeklyInvoiceDrafts.offers(s,plan(s,work),BestellingInbox.Snapshot())
    @Test fun directDraftIsUniqueAndTracksWorkWithoutSending(){
        val offer=direct().single()
        val s=WeeklyInvoiceDrafts.reconcile(state,listOf(offer))
        val draft=s.invoiceDrafts.single()
        assertEquals(320.0,draft.origin!!.subtotal,.001)
        assertEquals(s,WeeklyInvoiceDrafts.reconcile(s,direct(s)))
        assertTrue(s.proformas.isEmpty());assertTrue(s.sentInvoices.isEmpty())
        val changed=rows.map{it.copy(end=1005)}
        val next=WeeklyInvoiceDrafts.reconcile(s,direct(s,changed)).invoiceDrafts.single()
        assertEquals(draft.id,next.id);assertEquals(360.0,next.origin!!.subtotal,.001)
        assertNull(WeeklyInvoiceDrafts.currentOffer(s,draft,direct(s,changed)))
    }
    @Test fun manualDraftDeletionAndVatChangeNeverProduceDuplicate(){
        val s=WeeklyInvoiceDrafts.reconcile(state,direct())
        val draft=s.invoiceDrafts.single()
        val manual=s.copy(invoiceDrafts=listOf(draft.copy(origin=null)))
        assertEquals(manual,WeeklyInvoiceDrafts.reconcile(manual,direct(manual)))
        val removed=WeeklyInvoiceDrafts.remove(s,draft)
        assertEquals(removed,WeeklyInvoiceDrafts.reconcile(removed,direct(removed)))
        val changed=s.copy(customers=listOf(customer.copy(btw="BE0000000002")))
        assertEquals(changed,WeeklyInvoiceDrafts.reconcile(changed,direct(changed)))
        assertNull(WeeklyInvoiceDrafts.currentOffer(changed,draft,direct(changed)))
    }
    @Test fun proformaAndBestellingAreIndependentWithoutRedundantApproval(){
        val s=state.copy(customers=listOf(customer.copy(proformaRequired=true)))
        val prepared=WeeklyInvoiceDrafts.preparePeriod(s,plan(s),BestellingInbox.Snapshot())
        assertEquals(1,prepared.proformas.size)
        assertEquals(1,prepared.invoiceDrafts.size)
        assertEquals("",prepared.invoiceDrafts.single().reference)
        assertTrue(prepared.sentInvoices.isEmpty())
        val orderCustomer=customer.copy(proformaRequired=true,workflow=CustomerWorkflow(bestellingRequired=true,bestellingMailTracking=true))
        val waiting=state.copy(customers=listOf(orderCustomer))
        val withProforma=WeeklyInvoiceDrafts.preparePeriod(waiting,plan(waiting),BestellingInbox.Snapshot())
        assertEquals(1,withProforma.proformas.size)
        assertTrue(withProforma.invoiceDrafts.isEmpty())
        val order=Bestelling("BE000001",project.code,50,320.0,2026)
        val mailSource=BestellingMailSource("synthetic","1","Bestelling.pdf","2026-12-10T08:00:00Z",
            "orders@example.test",listOf(customer.name),"Synthetic",500)
        val candidate=BestellingMailCandidate(mailSource,order,pdfSha256="a".repeat(64))
        val mail=BestellingInbox.Snapshot(configured=true,candidates=listOf(candidate))
        val ready=WeeklyInvoiceDrafts.preparePeriod(withProforma,plan(withProforma),mail)
        assertEquals(1,ready.invoiceDrafts.size)
        assertEquals(order.reference,ready.invoiceDrafts.single().reference)
        assertTrue(ready.sentInvoices.isEmpty())
        assertFalse(ready.proformas.single().exported)
        assertTrue(ready.proformas.single().reference.isBlank())
        assertTrue(WeeklyInvoiceDrafts.offers(ready,plan(ready),mail.copy(truncated=true)).isEmpty())
    }
    @Test fun orderRequiredWithoutProformaUsesExactYearAndCustomerEvenWithSharedSender(){
        val belgium=customer.copy(name="Synthetic BE",country="BE",btw="BE0000000001")
        val netherlands=customer.copy(name="Synthetic NL",country="NL",btw="NL000000001B01",
            workflow=CustomerWorkflow(bestellingRequired=true,bestellingMailTracking=true))
        val site=project.copy(customerName=" synthetic nl ")
        val company=state.copy(customers=listOf(belgium,netherlands),projects=listOf(site))
        val work=plan(company)
        assertEquals(netherlands,work.sources.single().customer)
        assertTrue(direct(company).isEmpty())
        fun candidate(names:List<String>,year:Int?=2026)=BestellingMailCandidate(
            BestellingMailSource("synthetic","1","Bestelling.pdf","2026-12-10T08:00:00Z",
                "orders@example.test",names,"Synthetic",500),
            Bestelling("NL000001",project.code,50,320.0,year),pdfSha256="a".repeat(64))
        fun mail(vararg items:BestellingMailCandidate)=BestellingInbox.Snapshot(configured=true,candidates=items.toList())
        val valid=candidate(listOf(belgium.name,netherlands.name))
        val offers=WeeklyInvoiceDrafts.offers(company,work,mail(valid))
        val offer=offers.single()
        assertEquals("NL000000001B01",offer.origin.customerVat)
        assertNull(offer.match!!.proforma)
        assertNotNull(offer.match.direct)
        val ready=WeeklyInvoiceDrafts.preparePeriod(company,work,mail(valid))
        assertTrue(ready.proformas.isEmpty())
        assertEquals(valid.order!!.reference,ready.invoiceDrafts.single().reference)
        assertTrue(ready.sentInvoices.isEmpty())
        assertEquals(offer.match,BestellingInbox.requireMatchingReview(ready,mail(valid),offer.match,work.sources.single()))
        assertThrows(IllegalStateException::class.java){
            BestellingInbox.requireMatchingReview(ready,mail(valid),offer.match,null)
        }
        assertTrue(WeeklyInvoiceDrafts.offers(company,work,mail(candidate(listOf(belgium.name)))).isEmpty())
        assertTrue(WeeklyInvoiceDrafts.offers(company,work,mail(candidate(listOf(netherlands.name),year=null))).isEmpty())
        assertTrue(WeeklyInvoiceDrafts.offers(company,work,mail(valid,valid.copy(pdfSha256="b".repeat(64)))).isEmpty())
        val ambiguous=company.copy(customers=listOf(netherlands,belgium.copy(name=netherlands.name)))
        assertTrue(plan(ambiguous).sources.isEmpty())
    }

    @Test fun completedInvoicePreventsAutomaticDraftAndRetainsLedger(){
        val s=WeeklyInvoiceDrafts.reconcile(state,direct())
        val inv=SentInvoice("TEST-INV","10/12/2026",customer.name,label,320.0,
            workYear=2026,workWeek=50,workProjectCode=project.code,workCustomerVat=customer.btw)
        val sent=s.copy(sentInvoices=listOf(inv))
        val next=WeeklyInvoiceDrafts.reconcile(sent,direct(sent))
        assertTrue(next.invoiceDrafts.isEmpty());assertEquals(listOf(inv),next.sentInvoices)
    }
}
