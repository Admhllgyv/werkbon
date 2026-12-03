package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Compatibility checks for existing local records. No Billit requests are made. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BusinessRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun existingDataSurvivesLoadAndSave() {
        File(context.filesDir, "werkbon_data.json").writeText("""
            {"compName":"ADM TECHNICS","compStreet":"Scheepvaartstraat","compHouseNumber":"5",
             "compZipCode":"3590","compCity":"Diepenbeek","compCountry":"BE",
             "compEmail":"example@example.com","compGsm":"000","compBtw":"BE0707743276",
             "compIban":"BE9868932157293","compBic":"GKCCBEBB","compLogoPath":"",
             "themeName":"orange","workers":[{"name":"Adem","rate":25}],
             "projects":[{"code":"E260315","name":"Kruidvat Groningen","customerName":"FVDL BE"}],
             "categories":["Malzeme"],
             "customers":[{"name":"FVDL BE","street":"Handelsweg","houseNumber":"1","zipCode":"5683PS","city":"Best","country":"NL","btw":"BE1004539918","rate":46.61}],
             "proformas":[{"id":"PF-2026-014","projectName":"E260315 - Kruidvat Groningen","date":"23/11/2026","items":[{"description":"Werk","quantity":84.75,"price":46.61}],"note":"","year":2026,"week":48,"subtotal":4170.84,"reference":"BE261825 / E260315","invoiceNumber":"2026W48-01-007"}],
             "sentInvoices":[{"invoiceNumber":"2026W48-01-007","date":"03/12/2026 20:00","customerName":"FVDL BE","projectName":"E260315 - Kruidvat Groningen","amount":4170.84,"reference":"BE261825 / E260315","workYear":2026,"workWeek":48,"workProjectCode":"E260315","workCustomerVat":"BE1004539918"}]}
        """.trimIndent())
        val loaded = Store.load(context)
        assertEquals("NL", loaded.customers.single().country)
        assertEquals("GKCCBEBB", loaded.compBic)
        assertEquals("BE261825 / E260315", loaded.proformas.single().reference)
        assertEquals("E260315", loaded.sentInvoices.single().workProjectCode)
        Store.save(context, loaded)
        assertEquals(loaded, Store.load(context))
    }

    @Test fun hoursAndExpensesRetainTheExistingWeekKeys() {
        val work = listOf(WorkEntry(0,"E260315 - Kruidvat Groningen","Adem",420,45,945))
        WeekStore.save(context, mapOf("2026-W48" to work))
        assertEquals(work, WeekStore.load(context)["2026-W48"])
        assertEquals(8.0, WeekStore.load(context).getValue("2026-W48").single().hours(), 0.001)
        val receipts = listOf(Expense("receipt-1",0,work.single().project,"Parking",12.34,"receipt-1.jpg"))
        ExpenseStore.save(context,mapOf("2026-W48" to receipts))
        assertEquals(receipts, ExpenseStore.load(context)["2026-W48"])
    }

    @Test fun customerOrderReferencesAreReadWithoutGeneratingNewNumbers() {
        val result = BestellingReader.parse("Bestellingsnr: BE261825 / E260315\nWerk week 48\nTotaalbedrag: € 4.170,84")
        assertEquals("BE261825 / E260315", result.reference)
        assertEquals(48, result.week)
        assertEquals(4170.84, result.amount, .001)
        assertThrows(IllegalStateException::class.java) {
            BestellingReader.parse("Bestellingsnr: BE261825 / E260315\nweek 48 week 49\nTotaalbedrag: € 4.170,84")
        }
    }

    @Test fun sameProjectWeekIsBlockedButAnotherProjectAndVatRemainAllowed() {
        val customers=listOf(
            Customer("FVDL BE",btw="BE1004539918"),
            Customer("FVDL NL",btw="NL857297582B02")
        )
        val projects=listOf(Project("E260315","Groningen","FVDL BE"),Project("E260111","Nieuwpoort","FVDL BE"),Project("E260320","Hasselt","FVDL NL"))
        val invoice=SentInvoice("2026W48-01-007","03/12/2026","FVDL BE","E260315 - Groningen",4170.84,
            "BE261825 / E260315",2026,48,"E260315","BE1004539918")
        val state=Store.defaults().copy(customers=customers, projects=projects,sentInvoices=listOf(invoice))
        assertNotNull(BillitManager.duplicateWork(state,"E260315 - Groningen",2026,48))
        assertNull(BillitManager.duplicateWork(state,"E260111 - Nieuwpoort",2026,48))
        assertNull(BillitManager.duplicateWork(state,"E260320 - Hasselt",2026,48))
        assertNull(BillitManager.duplicateWork(state,"E260315 - Groningen",2026,49))
        val older=state.copy(sentInvoices=listOf(invoice.copy(workYear=0,workWeek=0,workProjectCode="",workCustomerVat="")))
        assertNotNull(BillitManager.duplicateWork(older,"E260315 - Groningen",2026,48))
    }

    @Test fun monthReportsSplitYearBoundariesWithoutChangingBillingYear() {
        val row=WorkEntry(4,"E260315 - Groningen","Adem",420,45,945)
        val records=reportWork(mapOf("2026-W53" to listOf(row)))
        assertEquals(java.time.LocalDate.of(2027,1,1),records.single().date)
        assertEquals(2026,records.single().year)
        val customer=Customer("FRIED VAN DE LAAR TOTAALTECHNIEK BE",btw="BE1004539918",rate=999.0)
        val state=Store.defaults().copy(customers=listOf(customer),projects=listOf(Project("E260315","Groningen",customer.name)))
        assertEquals(372.88,reportAmount(state,records),.001)
        assertEquals(384.0,reportAmount(state,records.map { it.copy(year=2027) }),.001)
    }

    @Test fun estimatesResolveUniqueRenamedProjectsAndExposeMissingMatches() {
        val customer=Customer("Example customer",btw="BE123",rate=32.0)
        val state=Store.defaults().copy(customers=listOf(customer),projects=listOf(Project("E260315","New name"," Example customer ")))
        val matched=WorkEntry(0,"E260315 - Old name","Adem",420,45,945)
        val missing=matched.copy(project="E999999 - Unknown")
        val result=estimateWork(state,listOf(matched,missing),2026)
        assertEquals(256.0,result.amount,.001)
        assertEquals(16.0,result.hours,.001)
        assertEquals(listOf(missing.project),result.missingLabels)
        val ambiguous=state.copy(projects=state.projects+Project("E260315","Another project",customer.name))
        assertNull(resolveProject(ambiguous,matched.project))
    }

}
