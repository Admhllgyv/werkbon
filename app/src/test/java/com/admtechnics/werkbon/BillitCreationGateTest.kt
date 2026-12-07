package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class BillitCreationGateTest {
    @Test fun liveRequiresExplicitApprovalForExactPartyAndSeparateWorkPeriod(){
        val prod=InvoiceEnvironment.PRODUCTION
        BillitCreationGate.validate(prod,"VF2026001",2026,48,true,"12","12")
        assertThrows(IllegalArgumentException::class.java){BillitCreationGate.validate(prod,"VF2026001",2026,48,false,"12","12")}
        assertThrows(IllegalArgumentException::class.java){BillitCreationGate.validate(prod,"VF2026001",2026,48,true,"13","12")}
        assertThrows(IllegalArgumentException::class.java){BillitCreationGate.validate(prod,"VF2026001",2026,54,true,"12","12")}
        assertThrows(IllegalArgumentException::class.java){BillitCreationGate.validate(prod,"",2026,48,true,"12","12")}
    }
    @Test fun hostsNeverFallbackAcrossEnvironments(){
        assertEquals("https://api.billit.be",BillitCreationGate.host(InvoiceEnvironment.PRODUCTION))
        assertEquals("https://api.sandbox.billit.be",BillitCreationGate.host(InvoiceEnvironment.SANDBOX))
        assertThrows(IllegalStateException::class.java){BillitCreationGate.host(InvoiceEnvironment.UNKNOWN)}
        BillitCreationGate.validate(InvoiceEnvironment.SANDBOX,"2026W48-01-001",2026,48,false,"12","")
        assertThrows(IllegalArgumentException::class.java){BillitCreationGate.validate(InvoiceEnvironment.SANDBOX,"2026W48-01-001",2026,48,true,"12","12")}
    }
}
