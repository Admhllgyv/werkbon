package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class TeamProjectKeysTest {
    private val a=Project("REF1","Site A","Client","City A")
    private val b=Project("REF1","Site B","Client","City B")
    private fun bind(p:Project,key:String,id:String)=TeamProjectKeys.Binding(key,id,p.code,p.name,p.customerName)

    @Test fun sameCustomerReferenceWithDifferentNamesHasDistinctKeys() {
        val keys=TeamProjectKeys.plan(listOf(a,b),emptyList())
        assertEquals(2,keys.values.toSet().size)
        assertEquals(keys,TeamProjectKeys.plan(listOf(b,a),emptyList()))
        assertEquals(TeamProjectKeys.legacy(a),TeamProjectKeys.plan(listOf(a),emptyList()).getValue(TeamProjectKeys.label(a)))
    }
    @Test fun legacyBindingStaysWithItsProjectAndNewKeySurvivesRemovalOfSibling() {
        val old=bind(a,TeamProjectKeys.legacy(a),"existing-a")
        val keys=TeamProjectKeys.plan(listOf(a,b),listOf(old))
        assertEquals(old.key,keys.getValue(TeamProjectKeys.label(a)))
        val newer=bind(b,keys.getValue(TeamProjectKeys.label(b)),"existing-b")
        assertNotEquals(old.key,newer.key)
        assertEquals(newer.key,TeamProjectKeys.plan(listOf(b),listOf(old,newer)).getValue(TeamProjectKeys.label(b)))
        assertEquals(newer.key,TeamProjectKeys.boundKey(b,listOf(old,newer)))
        assertEquals(old.key,TeamProjectKeys.boundKey(a.copy(city="Corrected city"),listOf(old,newer)))
        assertEquals(newer.key,TeamProjectKeys.plan(listOf(b),listOf(old)).getValue(TeamProjectKeys.label(b)))
    }
    @Test fun ambiguousLocalLabelsOrServerBindingsFailClosed() {
        assertThrows(IllegalArgumentException::class.java) {
            TeamProjectKeys.plan(listOf(a,a.copy(city="Other")),emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            TeamProjectKeys.plan(listOf(a),listOf(bind(a,TeamProjectKeys.legacy(a),"one"),bind(a,TeamProjectKeys.distinct(a),"two")))
        }
    }
}
