package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class TeamHolidaysTest {
    @Test fun easterAndCountryMarkersMatchPortalRules() {
        assertEquals(LocalDate.of(2027,3,28),teamEaster(2027))
        val holidays=teamHolidays(2027)
        assertEquals(setOf("BE","NL"),holidays[LocalDate.of(2027,3,29)]!!.map { it.country }.toSet())
        assertEquals(listOf("BE"),holidays[LocalDate.of(2027,7,21)]!!.map { it.country })
        assertEquals(listOf("NL"),holidays[LocalDate.of(2027,12,26)]!!.map { it.country })
        assertEquals(10,holidays.values.flatten().count { it.country=="BE" })
    }
    @Test fun kingsDayMovesToSaturdayWhenSunday() {
        val holidays=teamHolidays(2025)
        assertTrue(holidays[LocalDate.of(2025,4,26)]!!.any { it.country=="NL" && it.label=="Kral Günü" })
        assertFalse(holidays[LocalDate.of(2025,4,27)].orEmpty().any { it.label=="Kral Günü" })
    }
}
