package moe.okay.hermes_master.core.notifications

import moe.okay.hermes_master.core.model.ApprovalPath
import moe.okay.hermes_master.core.model.NotificationPreferences
import moe.okay.hermes_master.core.model.PendingApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDecisionEngineTest {

    private val defaultPrefs = NotificationPreferences()

    @Test
    fun approval_firesWhenBackgroundedOrDifferentSessionAndRespectsThrottle() {
        val engine = NotificationDecisionEngine(throttleWindowMs = 1_500L)
        val approval = PendingApproval(
            key = "pathB:p-1",
            path = ApprovalPath.PATH_B_CANONICAL_EVENT,
            sessionId = "sess-other",
            toolName = "terminal",
            command = "rm -rf build",
        )

        // Suppressed when in foreground on same active session
        assertFalse(
            engine.shouldNotifyApproval(
                prefs = defaultPrefs,
                approval = approval,
                isAppForeground = true,
                activeSessionId = "sess-other",
                nowMs = 1_000L,
            ),
        )

        // Fires in foreground when targeting a different session
        assertTrue(
            engine.shouldNotifyApproval(
                prefs = defaultPrefs,
                approval = approval,
                isAppForeground = true,
                activeSessionId = "sess-current",
                nowMs = 2_000L,
            ),
        )

        // Throttled within 1500ms window
        assertFalse(
            engine.shouldNotifyApproval(
                prefs = defaultPrefs,
                approval = approval,
                isAppForeground = false,
                activeSessionId = "sess-other",
                nowMs = 3_000L,
            ),
        )

        // Fires again once throttle window expires
        assertTrue(
            engine.shouldNotifyApproval(
                prefs = defaultPrefs,
                approval = approval,
                isAppForeground = false,
                activeSessionId = "sess-other",
                nowMs = 4_000L,
            ),
        )

        // Suppressed when approvals toggle or master switch off
        assertFalse(
            engine.shouldNotifyApproval(
                prefs = defaultPrefs.copy(notifyApprovals = false),
                approval = approval,
                isAppForeground = false,
                activeSessionId = "sess-other",
                nowMs = 10_000L,
            ),
        )
        assertFalse(
            engine.shouldNotifyApproval(
                prefs = defaultPrefs.copy(enabled = false),
                approval = approval,
                isAppForeground = false,
                activeSessionId = "sess-other",
                nowMs = 12_000L,
            ),
        )
    }

    @Test
    fun turnDoneAndError_fireOnlyWhenBackgroundedAndRespectToggles() {
        val engine = NotificationDecisionEngine(throttleWindowMs = 1_500L)

        assertFalse(
            engine.shouldNotifyTurnDone(
                prefs = defaultPrefs,
                sessionId = "sess-1",
                isError = false,
                isAppForeground = true,
                nowMs = 1_000L,
            ),
        )
        assertTrue(
            engine.shouldNotifyTurnDone(
                prefs = defaultPrefs,
                sessionId = "sess-1",
                isError = false,
                isAppForeground = false,
                nowMs = 2_000L,
            ),
        )
        assertFalse(
            engine.shouldNotifyTurnDone(
                prefs = defaultPrefs.copy(notifyTurnComplete = false),
                sessionId = "sess-2",
                isError = false,
                isAppForeground = false,
                nowMs = 3_000L,
            ),
        )
        assertTrue(
            engine.shouldNotifyTurnDone(
                prefs = defaultPrefs.copy(notifyTurnComplete = false, notifyTurnError = true),
                sessionId = "sess-2",
                isError = true,
                isAppForeground = false,
                nowMs = 4_000L,
            ),
        )
    }

    @Test
    fun inbox_suppressedOnlyWhenInboxTabVisibleInForeground() {
        val engine = NotificationDecisionEngine(throttleWindowMs = 1_500L)

        assertFalse(
            engine.shouldNotifyInbox(
                prefs = defaultPrefs,
                itemId = "cron-1",
                isAppForeground = true,
                isInboxVisible = true,
                nowMs = 1_000L,
            ),
        )
        assertTrue(
            engine.shouldNotifyInbox(
                prefs = defaultPrefs,
                itemId = "cron-1",
                isAppForeground = true,
                isInboxVisible = false,
                nowMs = 2_000L,
            ),
        )
        assertTrue(
            engine.shouldNotifyInbox(
                prefs = defaultPrefs,
                itemId = "cron-2",
                isAppForeground = false,
                isInboxVisible = true,
                nowMs = 5_000L,
            ),
        )
    }

    @Test
    fun formatTurnDoneBody_stripsAnsiNormalizesWhitespaceTruncatesAndFallsBack() {
        assertEquals(
            "Message complete.",
            NotificationDecisionEngine.formatTurnDoneBody("   \u001B[32m  \u001B[0m ", "Message complete."),
        )

        val formatted = NotificationDecisionEngine.formatTurnDoneBody(
            "\u001B[1;32mBuild passed\u001B[0m\n   all checks green",
            "Message complete.",
        )
        assertEquals("Build passed all checks green", formatted)

        val veryLong = "word ".repeat(50)
        val truncated = NotificationDecisionEngine.formatTurnDoneBody(veryLong, "Message complete.")
        assertTrue(truncated.length <= NotificationDecisionEngine.TURN_DONE_BODY_MAX_CHARS)
        assertTrue(truncated.endsWith("…"))
    }
}
