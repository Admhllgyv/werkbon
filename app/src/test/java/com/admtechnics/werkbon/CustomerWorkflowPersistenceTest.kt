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
        assertEquals("Onay gerekmiyor", proformaStatusLabel(optedOut, optedOut.proformas.single()))
    }
}
