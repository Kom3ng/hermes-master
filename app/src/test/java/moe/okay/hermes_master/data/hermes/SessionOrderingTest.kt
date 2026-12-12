package moe.okay.hermes_master.data.hermes

import moe.okay.hermes_master.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionOrderingTest {
    @Test
    fun sortForDisplay_placesPinnedBeforeNewerUnpinned_andSortsByRecency() {
        val sessions = listOf(
            SessionSummary(sessionId = "recent-new", title = "Recent New", updatedAtEpochMs = 3_000L, pinned = false),
            SessionSummary(sessionId = "pinned-old", title = "Pinned Old", updatedAtEpochMs = 1_000L, pinned = true),
            SessionSummary(sessionId = "pinned-new", title = "Pinned New", updatedAtEpochMs = 2_000L, pinned = true),
            SessionSummary(sessionId = "recent-old", title = "Recent Old", updatedAtEpochMs = 500L, pinned = false),
        )

        val sorted = SessionOrdering.sortForDisplay(sessions)

        assertEquals(
            listOf("pinned-new", "pinned-old", "recent-new", "recent-old"),
            sorted.map { it.sessionId },
        )
    }

    @Test
    fun pickInitialSessionId_prioritizesCurrentThenPreferredThenNonCron() {
        val sessions = listOf(
            SessionSummary(sessionId = "cron-daily", title = "每天提醒打Advent of Code", source = "cron", updatedAtEpochMs = 5_000L),
            SessionSummary(sessionId = "gui-1", title = "Normal Chat", source = "gui", updatedAtEpochMs = 2_000L),
            SessionSummary(sessionId = "gui-2", title = "Older Chat", source = "gui", updatedAtEpochMs = 1_000L),
        )

        assertEquals(
            "gui-2",
            SessionOrdering.pickInitialSessionId(sessions, currentActiveSessionId = "gui-2", preferredSessionId = "gui-1"),
        )
        assertEquals(
            "gui-2",
            SessionOrdering.pickInitialSessionId(sessions, currentActiveSessionId = "missing", preferredSessionId = "gui-2"),
        )
        assertEquals(
            "gui-1",
            SessionOrdering.pickInitialSessionId(sessions, currentActiveSessionId = null, preferredSessionId = "missing"),
        )
        assertEquals(
            "cron-daily",
            SessionOrdering.pickInitialSessionId(listOf(sessions.first()), currentActiveSessionId = null, preferredSessionId = null),
        )
        assertNull(
            SessionOrdering.pickInitialSessionId(emptyList(), currentActiveSessionId = null, preferredSessionId = null),
        )
    }
}
