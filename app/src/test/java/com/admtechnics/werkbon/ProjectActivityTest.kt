package com.admtechnics.werkbon

import org.junit.Assert.*
import org.junit.Test

class ProjectActivityTest{
    @Test fun onlyAddedOrChangedRowsPromoteProject(){
        val a=WorkEntry(0,"A","Worker",420,45,945)
        val b=WorkEntry(0,"B","Worker",420,45,945)
        val previous=mapOf("2026-W48" to listOf(a,b))
        assertTrue(ProjectActivity.changedLabels(previous,mapOf("2026-W48" to listOf(b,a))){it.project}.isEmpty())
        assertTrue(ProjectActivity.changedLabels(previous,mapOf("2026-W48" to listOf(b))){it.project}.isEmpty())
        assertEquals(setOf("A"),ProjectActivity.changedLabels(previous,mapOf("2026-W48" to listOf(a.copy(end=1000),b))){it.project})
        assertEquals(setOf("B"),ProjectActivity.changedLabels(previous,mapOf("2026-W48" to listOf(a,b,b))){it.project})
    }
    @Test fun activePickerUsesSavedActivityAndLegacyDatesWithoutArchivedProjects(){
        val alpha=Project("A","Alpha")
        val zulu=Project("Z","Zulu")
        val archived=Project("X","Archived",archived=true,createdAt=Long.MAX_VALUE)
        val state=Store.defaults().copy(projects=listOf(alpha,zulu,archived))
        val older=WorkEntry(0,"A - Alpha","Synthetic worker",420,45,945)
        val newer=older.copy(project="Z - Zulu",day=1)
        val work=reportWork(mapOf("2026-W48" to listOf(older,newer)))
        assertEquals(listOf("Z - Zulu","A - Alpha"),ProjectActivity.activeLabels(state,emptyMap(),work,emptyList()))
        assertEquals(listOf("A - Alpha","Z - Zulu"),ProjectActivity.activeLabels(state,
            mapOf("A - Alpha" to Long.MAX_VALUE/2),work,emptyList()))
    }

    @Test fun newAndRecentlySavedProjectsRankAboveOldWithoutMovingArchived(){
        val a=Project("A","Alpha",createdAt=10)
        val b=Project("B","Bravo",createdAt=20)
        val c=Project("C","Charlie",archived=true,createdAt=40)
        val state=Store.defaults().copy(projects=listOf(a,b,c))
        assertEquals(listOf(b,a,c),ProjectActivity.ranked(state,emptyMap(),emptyList(),emptyList()))
        assertEquals(listOf(a,b,c),ProjectActivity.ranked(state,mapOf("A - Alpha" to 30L),emptyList(),emptyList()))
    }
}
