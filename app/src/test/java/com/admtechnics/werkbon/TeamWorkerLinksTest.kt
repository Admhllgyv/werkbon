package com.admtechnics.werkbon

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TeamWorkerLinksTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val url = "https://team.example.test"
    private val names = listOf("Worker A","Worker B")
    private val choices = mapOf("Worker A" to "account-a","Worker B" to "account-b")

    @Test fun failedSyncOrLeavingScreenRetainsDraftButDoesNotAuthorizeAutomaticUpload() {
        TeamWorkerLinks.saveDraft(ctx,url,choices)
        assertTrue(TeamWorkerLinks.hasDraft(ctx,url))
        assertEquals(choices,TeamWorkerLinks.selection(ctx,url,names))
        assertEquals(mapOf("Worker A" to "","Worker B" to ""),TeamWorkerLinks.confirmed(ctx,url,names))
        assertEquals(mapOf("Worker A" to "","Worker B" to ""),TeamWorkerLinks.selection(ctx,"https://other.example.test",names))
        // Re-opening the settings uses the persisted draft, not a transient Compose map.
        assertEquals(choices,TeamWorkerLinks.selection(ctx,url,names))
        TeamWorkerLinks.confirm(ctx,url,choices)
        assertFalse(TeamWorkerLinks.hasDraft(ctx,url))
        assertEquals(choices,TeamWorkerLinks.confirmed(ctx,url,names))
        assertEquals(choices,TeamWorkerLinks.selection(ctx,url,names))
    }

    @Test fun newPendingChoiceDoesNotReplaceConfirmedMappingUntilSuccess() {
        TeamWorkerLinks.confirm(ctx,url,choices)
        val revised = choices + ("Worker B" to "account-c")
        TeamWorkerLinks.saveDraft(ctx,url,revised)
        TeamWorkerLinks.confirm(ctx,url,choices)
        assertTrue(TeamWorkerLinks.hasDraft(ctx,url))
        assertEquals(revised,TeamWorkerLinks.selection(ctx,url,names))
        assertEquals(choices,TeamWorkerLinks.confirmed(ctx,url,names))
        TeamWorkerLinks.confirm(ctx,url,revised)
        assertFalse(TeamWorkerLinks.hasDraft(ctx,url))
        assertEquals(revised,TeamWorkerLinks.confirmed(ctx,url,names))
    }

    @Test fun emptyOrDuplicateChoicesRemainUnconfirmed() {
        val incomplete = choices + ("Worker B" to "")
        TeamWorkerLinks.saveDraft(ctx,url,incomplete)
        assertThrows(IllegalArgumentException::class.java) { TeamWorkerLinks.confirm(ctx,url,incomplete) }
        assertThrows(IllegalArgumentException::class.java) {
            TeamWorkerLinks.confirm(ctx,url,mapOf("Worker A" to "same","Worker B" to "same"))
        }
        assertEquals(incomplete,TeamWorkerLinks.selection(ctx,url,names))
        assertTrue(TeamWorkerLinks.hasDraft(ctx,url))
    }
}
