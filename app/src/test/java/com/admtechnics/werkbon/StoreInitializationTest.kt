package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoreInitializationTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun firstLaunchDoesNotInventWorkersCustomersOrProjects() {
        val initial = Store.load(context)
        assertTrue(initial.workers.isEmpty())
        assertTrue(initial.customers.isEmpty())
        assertTrue(initial.projects.isEmpty())
        assertTrue(initial.proformas.isEmpty())
        assertTrue(initial.sentInvoices.isEmpty())
        Store.save(context, initial)
        assertEquals(initial, Store.load(context))
    }

    @Test fun savedCatalogAndRatesArePreservedOnLoad() {
        val customer = Customer("Example customer", btw = "BE0000000000", rate = 48.25)
        val saved = Store.defaults().copy(
            workers = listOf(Worker("Example worker", 25.75)),
            customers = listOf(customer),
            projects = listOf(Project("TEST-101", "Example project", customer.name))
        )
        Store.save(context, saved)
        assertEquals(saved, Store.load(context))
    }
}
