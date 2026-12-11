package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomerWorkflowPersistenceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val customer = Customer("GÖZEN", btw = "BE0123456789", proformaRequired = false)
    private val project = Project("G26001", "Antwerpen", customer.name)

    @Test fun archivedCustomerRetainsHistoricProjectRatesAcrossBackupAndRestore() {
        val missing=Store.defaults().copy(customers=emptyList(),projects=emptyList())
        val archive=missing.copy(customers=listOf(customer.copy(archived=true)),projects=listOf(project))
        Store.save(context,archive)
        val export=BackupManager.createBackup(context)
        Store.save(context,missing)
        BackupManager.restoreData(context,export)
        val restored=Store.load(context)
        assertTrue(restored.customers.single().archived)
        assertEquals(customer.rate,customerForProject(restored,TeamProjectKeys.label(project))!!.rate,0.0)
    }

    @Test fun customerPreferenceAndNewDocumentCreationModeSurviveSaveAndReload() {
        val statement = Proforma("new-statement", "G26001 - Antwerpen", "04/12/2026", emptyList(),
            year = 2026, week = 48, subtotal = 256.0, approvalRequired = false, customerVat = "BE0123456789")
        val state = Store.defaults().copy(customers = listOf(customer), projects = listOf(project), proformas = listOf(statement))
        Store.save(context, state)
        val loaded = Store.load(context)
        assertFalse(loaded.customers.single().proformaRequired)
        assertEquals(false, loaded.proformas.single().approvalRequired)
        assertEquals("BE0123456789", loaded.proformas.single().customerVat)
        assertEquals(state, loaded)
    }

    @Test fun olderCustomerWithoutPreferenceDefaultsToApprovalAndOlderRecordHasNoInventedSnapshot() {
        val oldRecord = Proforma("legacy", "G26001 - Antwerpen", "03/12/2026", emptyList(), year = 2026, week = 48, subtotal = 256.0)
        Store.save(context, Store.defaults().copy(customers = listOf(customer), projects = listOf(project), proformas = listOf(oldRecord)))
        val json = JSONObject(DataFiles.readText(context, "werkbon_data.json")!!)
        json.getJSONArray("customers").getJSONObject(0).remove("proformaRequired")
        json.getJSONArray("proformas").getJSONObject(0).remove("approvalRequired")
        json.getJSONArray("proformas").getJSONObject(0).remove("customerVat")
        DataFiles.writeText(context, "werkbon_data.json", json.toString())
        val loaded = Store.load(context)
        assertTrue(loaded.customers.single().proformaRequired)
        assertNull(loaded.proformas.single().approvalRequired)
        assertEquals("", loaded.proformas.single().customerVat)
        assertTrue(requiresProforma(loaded, loaded.proformas.single()))
        val optedOut = loaded.copy(customers = listOf(loaded.customers.single().copy(proformaRequired = false)))
        assertFalse(requiresProforma(optedOut, optedOut.proformas.single()))
        assertEquals("Çalışma dökümü", proformaDocumentLabel(optedOut, optedOut.proformas.single()))
        assertEquals("Çalışma dökümü", proformaStatusLabel(optedOut, optedOut.proformas.single()))
    }
    @Test fun yearlyAgreementsAreIndependentForBeAndNlAndPreserveSavedFinancialSnapshots() {
        val be=Customer("FRIED VAN DE LAAR TOTAALTECHNIEK BE",btw="BE1004539918",rate=46.61)
        val nl=Customer("FRIED VAN DE LAAR TOTAALTECHNIEK NL",country="NL",btw="NL857297582B02",rate=46.61)
        val project=Project("E260315","Groningen",be.name)
        val statement=Proforma("saved-pf","E260315 - Groningen","06/12/2026",
            listOf(ProformaItem("Uren",8.0,46.61)),year=2026,week=48,subtotal=372.88,customerVat=be.btw)
        val invoice=SentInvoice("saved-invoice","06/12/2026",be.name,"E260315 - Groningen",372.88)
        val state=Store.defaults().copy(customers=listOf(be,nl),projects=listOf(project),proformas=listOf(statement),sentInvoices=listOf(invoice))
        val updated=state.copy(customers=listOf(be.copy(agreements=listOf(CustomerAgreement(2026,46.61),
            CustomerAgreement(2027,49.25,"New agreement"))),nl))
        Store.save(context,updated)
        val loaded=Store.load(context)
        assertEquals(updated,loaded)
        assertEquals(46.61,billingRate(loaded.customers[0],2026),0.0)
        assertEquals(49.25,billingRate(loaded.customers[0],2027),0.0)
        assertEquals(48.0,billingRate(loaded.customers[1],2027),0.0)
        assertEquals(statement,loaded.proformas.single())
        assertEquals(invoice,loaded.sentInvoices.single())
        val rows=listOf(WorkEntry(0,"E260315 - Groningen","Adem",420,45,945))
        assertEquals(394.0,estimateWork(loaded,rows,2027).amount,.001)
    }

    @Test fun missingLegacyAgreementFieldMigratesButExplicitDeletionSurvivesReload() {
        val old=Customer("FRIED VAN DE LAAR TOTAALTECHNIEK BE",btw="BE1004539918",rate=41.0)
        val original=Store.defaults().copy(customers=listOf(old))
        Store.save(context,original)
        val json=JSONObject(DataFiles.readText(context,"werkbon_data.json")!!)
        json.getJSONArray("customers").getJSONObject(0).remove("agreements")
        DataFiles.writeText(context,"werkbon_data.json",json.toString())
        val migrated=Store.load(context)
        assertEquals(listOf(CustomerAgreement(2026,46.61),CustomerAgreement(2027,48.0)),migrated.customers.single().agreements)
        Store.save(context,migrated.copy(customers=listOf(old.copy(agreements=emptyList()))))
        val deleted=Store.load(context).customers.single()
        assertTrue(deleted.agreements.isEmpty())
        assertEquals(41.0,billingRate(deleted,2027),0.0)
    }

    @Test fun invalidAgreementOrDuplicateYearCannotBePersistedOrSilentlyRestored() {
        assertThrows(IllegalArgumentException::class.java) { CustomerAgreement(2027,46.611) }
        assertThrows(IllegalArgumentException::class.java) { CustomerAgreement(2027,Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { CustomerAgreement(2027,-1.0) }
        assertThrows(IllegalArgumentException::class.java) { CustomerAgreement(2101,48.0) }
        assertEquals(46.61,parseAgreementPrice("46,61"),0.0)
        assertThrows(IllegalArgumentException::class.java) { parseAgreementPrice("46,611") }
        val state=Store.defaults().copy(customers=listOf(customer.copy(agreements=listOf(CustomerAgreement(2027,48.0)))))
        Store.save(context,state)
        val before=DataFiles.readText(context,"werkbon_data.json")
        assertThrows(IllegalArgumentException::class.java) {
            Store.save(context,state.copy(customers=listOf(customer.copy(agreements=listOf(CustomerAgreement(2027,48.0),CustomerAgreement(2027,49.0))))))
        }
        assertEquals(before,DataFiles.readText(context,"werkbon_data.json"))
        val json=JSONObject(before!!)
        val agreements=json.getJSONArray("customers").getJSONObject(0).getJSONArray("agreements")
        agreements.put(JSONObject().put("year",2027).put("hourlyRate",50))
        DataFiles.writeText(context,"werkbon_data.json",json.toString())
        assertThrows(IllegalArgumentException::class.java) { Store.load(context) }
    }


    @Test fun customerWorkflowIsIndependentByCustomerAndSurvivesLegacyMigration() {
        val f=Customer("FVDL BE",btw="BE1004539918",workflow=CustomerWorkflow(
            bestellingRequired=true,bestellingMailTracking=true))
        val n=Customer("FVDL NL",country="NL",btw="NL857297582B02",workflow=CustomerWorkflow(
            bestellingRequired=true,whatsappUpdates=false))
        val g=customer.copy(workflow=CustomerWorkflow(signatureRequired=true,signatureReminder=true))
        val state=Store.defaults().copy(customers=listOf(f,n,g))
        Store.save(context,state)
        assertEquals(state,Store.load(context))
        val switched=state.copy(customers=listOf(f.copy(workflow=f.workflow.copy(bestellingMailTracking=false)),n,g))
        Store.save(context,switched)
        assertEquals(switched,Store.load(context))
        val json=JSONObject(DataFiles.readText(context,"werkbon_data.json")!!)
        json.getJSONArray("customers").getJSONObject(0).remove("workflow")
        DataFiles.writeText(context,"werkbon_data.json",json.toString())
        val migrated=Store.load(context)
        assertEquals(CustomerWorkflow(),migrated.customers[0].workflow)
        assertEquals(n.workflow,migrated.customers[1].workflow)
        assertEquals(g.workflow,migrated.customers[2].workflow)
    }
}
