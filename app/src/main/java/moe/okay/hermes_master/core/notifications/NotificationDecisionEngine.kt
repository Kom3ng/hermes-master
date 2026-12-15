package moe.okay.hermes_master.core.notifications

import moe.okay.hermes_master.core.designsystem.text.AnsiTextParser
import moe.okay.hermes_master.core.model.NotificationPreferences
import moe.okay.hermes_master.core.model.PendingApproval

class NotificationDecisionEngine(
    private val throttleWindowMs: Long = DEFAULT_THROTTLE_WINDOW_MS,
) {
    private val lastFiredByKey = HashMap<String, Long>()
    private val lock = Any()

    fun shouldNotifyApproval(
        prefs: NotificationPreferences,
        approval: PendingApproval,
        isAppForeground: Boolean,
        activeSessionId: String?,
        nowMs: Long,
    ): Boolean {
        if (!prefs.enabled || !prefs.notifyApprovals) return false
        val isDifferentSession = approval.sessionId.isNotBlank() && approval.sessionId != activeSessionId
        if (isAppForeground && !isDifferentSession) return false
        return recordIfNotThrottled("approval:${approval.key}", nowMs)
    }

    fun shouldNotifyTurnDone(
        prefs: NotificationPreferences,
        sessionId: String,
        isError: Boolean,
        isAppForeground: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!prefs.enabled) return false
        val kindEnabled = if (isError) prefs.notifyTurnError else prefs.notifyTurnComplete
        if (!kindEnabled) return false
        if (isAppForeground) return false
        if (sessionId.isBlank()) return false
        val tag = if (isError) "err" else "done"
        return recordIfNotThrottled("turn:$tag:$sessionId", nowMs)
    }

    fun shouldNotifyInbox(
        prefs: NotificationPreferences,
        itemId: String,
        isAppForeground: Boolean,
        isInboxVisible: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!prefs.enabled || !prefs.notifyInbox) return false
        if (isAppForeground && isInboxVisible) return false
        if (itemId.isBlank()) return false
        return recordIfNotThrottled("inbox:$itemId", nowMs)
    }

    fun clearThrottleHistory() {
        synchronized(lock) {
            lastFiredByKey.clear()
        }
    }

    private fun recordIfNotThrottled(key: String, nowMs: Long): Boolean {
        synchronized(lock) {
            val iterator = lastFiredByKey.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (nowMs - entry.value >= throttleWindowMs) {
                    iterator.remove()
                }
            }
            if (lastFiredByKey.containsKey(key)) {
                return false
            }
            lastFiredByKey[key] = nowMs
            return true
        }
    }

    companion object {
        const val DEFAULT_THROTTLE_WINDOW_MS = 1_500L
        const val TURN_DONE_BODY_MAX_CHARS = 140

        private val WHITESPACE_REGEX = Regex("\\s+")

        fun formatTurnDoneBody(content: String?, fallback: String): String {
            val stripped = AnsiTextParser.stripAnsi(content.orEmpty())
                .replace(WHITESPACE_REGEX, " ")
                .trim()
            val source = stripped.ifBlank { fallback.trim() }
            if (source.length <= TURN_DONE_BODY_MAX_CHARS) return source
            return source.take(TURN_DONE_BODY_MAX_CHARS - 1).trimEnd() + "…"
        }
    }
}
