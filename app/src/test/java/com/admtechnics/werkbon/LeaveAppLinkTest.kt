package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class LeaveAppLinkTest {
    private val id = "27e2d57224364523b4ed4054eb309fde"
    private val prefix = "adm-werkbon://leave/$id"

    @Test
    fun matchesOnlyTheConfiguredHttpsPortal() {
        val link = requireNotNull(LeaveAppLink.parse("$prefix?origin=https%3A%2F%2Fteam.example.test"))
        assertEquals(id, link.requestId)
        assertTrue(link.matchesPortal("https://TEAM.example.test:443/"))
        assertFalse(link.matchesPortal("https://team.example.test:444"))
        assertFalse(link.matchesPortal("https://team.example.test.other.test"))
        assertFalse(link.matchesPortal("http://team.example.test"))
        assertFalse(link.matchesPortal("https://team.example.test/staff"))
    }

    @Test
    fun rejectsMalformedLinks() {
        for (invalid in listOf(
            "https://leave/$id?origin=https://team.example.test",
            "adm-werkbon://other/$id?origin=https://team.example.test",
            "adm-werkbon://leave:23/$id?origin=https://team.example.test",
            "$prefix/approve?origin=https://team.example.test",
            "$prefix?origin=https://team.example.test&approve=true",
            "$prefix?origin=https://team.example.test#approve",
            "$prefix?origin=https://attacker@team.example.test",
            "$prefix?origin=https://team.example.test/other",
            "$prefix?origin=https://team.example.test?mode=approve",
            "$prefix?origin=https://team.example.test:99999"
        )) assertNull(invalid, LeaveAppLink.parse(invalid))
    }
}
