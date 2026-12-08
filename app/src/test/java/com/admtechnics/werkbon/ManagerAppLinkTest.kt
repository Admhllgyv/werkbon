package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class ManagerAppLinkTest {
    private val id = "27e2d57224364523b4ed4054eb309fde"
    private val prefix = "adm-werkbon://leave/$id"

    @Test
    fun matchesOnlyTheConfiguredHttpsPortal() {
        val link = requireNotNull(ManagerAppLink.parse("$prefix?origin=https%3A%2F%2Fteam.example.test"))
        assertEquals(ManagerAppLink.Kind.LEAVE, link.kind)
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
        )) assertNull(invalid, ManagerAppLink.parse(invalid))
    }

    @Test
    fun routesTheExactCorrectionToTheSamePortal() {
        val link = requireNotNull(ManagerAppLink.parse("adm-werkbon://correction/$id?origin=https%3A%2F%2Fteam.example.test"))
        assertEquals(ManagerAppLink.Kind.CORRECTION, link.kind)
        assertEquals(id, link.requestId)
        assertTrue(link.matchesPortal("https://team.example.test"))
        assertFalse(link.matchesPortal("https://another.example.test"))
    }

    @Test
    fun routesTheExactSignatureToTheSamePortal() {
        val link = requireNotNull(ManagerAppLink.parse("adm-werkbon://signature/$id?origin=https%3A%2F%2Fteam.example.test"))
        assertEquals(ManagerAppLink.Kind.SIGNATURE, link.kind)
        assertEquals(id, link.requestId)
        assertTrue(link.matchesPortal("https://team.example.test"))
    }

    @Test
    fun routesTheExactWorkRecordToTheSamePortal() {
        val link = requireNotNull(ManagerAppLink.parse("adm-werkbon://work/$id?origin=https%3A%2F%2Fteam.example.test"))
        assertEquals(ManagerAppLink.Kind.WORK, link.kind)
        assertEquals(id, link.requestId)
        assertTrue(link.matchesPortal("https://team.example.test"))
    }

    @Test
    fun routesTheExactMissingWorkAlertToTheSamePortal() {
        val link = requireNotNull(ManagerAppLink.parse("adm-werkbon://missing/$id?origin=https%3A%2F%2Fteam.example.test"))
        assertEquals(ManagerAppLink.Kind.MISSING, link.kind)
        assertEquals(id, link.requestId)
        assertTrue(link.matchesPortal("https://team.example.test"))
    }

    @Test
    fun routesTheExactSummaryToThePairedPortal() {
        val link = requireNotNull(ManagerAppLink.parse("adm-werkbon://summary/$id?origin=https%3A%2F%2Fteam.example.test"))
        assertEquals(ManagerAppLink.Kind.SUMMARY, link.kind)
        assertEquals(id, link.requestId)
        assertTrue(link.matchesPortal("https://team.example.test"))
        assertFalse(link.matchesPortal("https://another.example.test"))
    }
}
