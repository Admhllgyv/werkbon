package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class ReminderScheduleValidationTest {
    @Test fun sixClocksMatchServerDefaultsAndRejectInvalidOrder() {
        val clocks = listOf("06:30","07:00","09:05","15:15","15:45","16:15")
        val minutes = clocks.map(::reminderClockMinutes)
        validateReminderClocks(minutes)
        assertEquals(clocks, minutes.map(::reminderClock))
        for (invalid in listOf(minutes.dropLast(1), minutes.reversed(), listOf(359)+minutes.drop(1),
            minutes.dropLast(1)+1260, listOf(390,390)+minutes.drop(2))) {
            assertThrows(IllegalArgumentException::class.java) { validateReminderClocks(invalid) }
        }
        for (invalid in listOf("6:30","06:60","24:00"," 06:30","xx:yy")) {
            assertThrows(IllegalArgumentException::class.java) { reminderClockMinutes(invalid) }
        }
    }
}
