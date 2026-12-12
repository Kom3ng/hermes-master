package moe.okay.hermes_master.data.hermes

import moe.okay.hermes_master.core.model.SessionSummary

/**
 * Pure session display ordering and startup target selection policy.
 *
 * Pinned sessions stay anchored at the top of the list ordered by recency; unpinned sessions follow
 * in recency order. On startup without a saved session, non-cron human chats take priority over
 * scheduled cron deliveries so recurring routines do not hijack the landing conversation.
 */
object SessionOrdering {
    fun isCronSession(session: SessionSummary): Boolean =
        session.source.equals("cron", ignoreCase = true)

    fun sortForDisplay(sessions: List<SessionSummary>): List<SessionSummary> =
        sessions.sortedWith(
            compareByDescending<SessionSummary> { it.pinned }
                .thenByDescending { it.updatedAtEpochMs }
                .thenByDescending { it.running }
                .thenBy { it.sessionId },
        )

    fun pickInitialSessionId(
        sessions: List<SessionSummary>,
        currentActiveSessionId: String?,
        preferredSessionId: String?,
    ): String? {
        if (!currentActiveSessionId.isNullOrBlank() && sessions.any { it.sessionId == currentActiveSessionId }) {
            return currentActiveSessionId
        }
        if (!preferredSessionId.isNullOrBlank() && sessions.any { it.sessionId == preferredSessionId }) {
            return preferredSessionId
        }
        return sessions.firstOrNull { !isCronSession(it) }?.sessionId
            ?: sessions.firstOrNull()?.sessionId
    }
}
