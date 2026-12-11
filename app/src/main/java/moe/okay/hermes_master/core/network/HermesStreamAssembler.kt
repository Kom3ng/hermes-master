package moe.okay.hermes_master.core.network

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.InboundFrame

/**
 * Manages per-session `seq` watermarks (LRU 256), `replayEpochBySession`, and `replayHold`
 * buffering during reconnects, plus UTF-16 `(turn_id, segment, offset)` streaming assembly.
 */
class HermesStreamAssembler(
    private val maxTrackedSessions: Int = DEFAULT_MAX_TRACKED_SESSIONS,
) {
    private val lock = Any()
    private val lastSeenSeq = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > maxTrackedSessions
    }
    private val replayEpochBySession = LinkedHashMap<String, String>()
    private val heldSessions = HashSet<String>()
    private val replayHoldBuffer = LinkedHashMap<String, MutableList<InboundFrame.Event>>()

    fun installReplayHold(sessionId: String) {
        synchronized(lock) {
            heldSessions.add(sessionId)
            replayHoldBuffer.getOrPut(sessionId) { mutableListOf() }.let { }
        }
    }

    fun isReplayHeld(sessionId: String): Boolean = synchronized(lock) {
        sessionId in heldSessions
    }

    fun watermarkSnapshot(): Map<String, Long> = synchronized(lock) {
        LinkedHashMap(lastSeenSeq)
    }

    fun epochSnapshot(): Map<String, String> = synchronized(lock) {
        LinkedHashMap(replayEpochBySession)
    }

    fun getLastSeenSeq(sessionId: String): Long? = synchronized(lock) {
        lastSeenSeq[sessionId]
    }

    fun getReplayEpoch(sessionId: String): String? = synchronized(lock) {
        replayEpochBySession[sessionId]
    }

    fun updateSessionWatermark(sessionId: String, seq: Long?, replayEpoch: String? = null) {
        synchronized(lock) {
            if (!replayEpoch.isNullOrBlank()) {
                val previousEpoch = replayEpochBySession[sessionId]
                if (previousEpoch != null && previousEpoch != replayEpoch) {
                    lastSeenSeq.remove(sessionId)
                }
                replayEpochBySession[sessionId] = replayEpoch
            }
            if (seq != null) {
                val existing = lastSeenSeq[sessionId]
                if (existing == null || seq > existing) {
                    lastSeenSeq[sessionId] = seq
                }
            }
        }
    }

    /**
     * Evaluates an inbound WS event against `replayHold` and `lastSeenSeq`.
     * Returns `null` if the event was parked in `replayHold` or deduplicated (`seq <= lastSeenSeq`).
     */
    fun onInboundEvent(event: InboundFrame.Event): InboundFrame.Event? {
        val sid = event.sessionId ?: return event
        synchronized(lock) {
            val incomingEpoch = event.replayEpoch
            if (!incomingEpoch.isNullOrBlank()) {
                val previousEpoch = replayEpochBySession[sid]
                if (previousEpoch != null && previousEpoch != incomingEpoch) {
                    lastSeenSeq.remove(sid)
                }
                replayEpochBySession[sid] = incomingEpoch
            }

            if (sid in heldSessions) {
                replayHoldBuffer.getOrPut(sid) { mutableListOf() }.add(event)
                return null
            }

            val seq = event.seq
            if (seq != null) {
                val previous = lastSeenSeq[sid]
                if (previous != null && seq <= previous) {
                    return null
                }
                lastSeenSeq[sid] = seq
            }
            return event
        }
    }

    /**
     * Releases `replayHold` for [sessionId] after `client.hello` or `session.events.since` finishes.
     * When [snapshotRequired] is true, discards stale deltas and emits a synthetic `session.replay_gap`.
     */
    fun releaseReplayHold(
        sessionId: String,
        replayedEvents: List<InboundFrame.Event>,
        snapshotRequired: Boolean,
        replayEpoch: String? = null,
    ): List<InboundFrame.Event> = synchronized(lock) {
        val parked = replayHoldBuffer.remove(sessionId).orEmpty()
        heldSessions.remove(sessionId)

        if (!replayEpoch.isNullOrBlank()) {
            val previousEpoch = replayEpochBySession[sessionId]
            if (previousEpoch != null && previousEpoch != replayEpoch) {
                lastSeenSeq.remove(sessionId)
            }
            replayEpochBySession[sessionId] = replayEpoch
        }

        if (snapshotRequired) {
            val gapEvent = InboundFrame.Event(
                type = "session.replay_gap",
                sessionId = sessionId,
                replayEpoch = replayEpoch ?: replayEpochBySession[sessionId],
                payload = buildJsonObject {
                    put("reason", "snapshot_required")
                },
            )
            return listOf(gapEvent)
        }

        val combined = (replayedEvents + parked)
            .sortedWith(compareBy<InboundFrame.Event> { it.seq ?: Long.MAX_VALUE })
        val accepted = mutableListOf<InboundFrame.Event>()
        for (event in combined) {
            val seq = event.seq
            if (seq != null) {
                val previous = lastSeenSeq[sessionId]
                if (previous != null && seq <= previous) continue
                lastSeenSeq[sessionId] = seq
            }
            accepted.add(event)
        }
        accepted
    }

    fun clearSession(sessionId: String) {
        synchronized(lock) {
            heldSessions.remove(sessionId)
            replayHoldBuffer.remove(sessionId)
            lastSeenSeq.remove(sessionId)
            replayEpochBySession.remove(sessionId)
        }
    }

    companion object {
        const val DEFAULT_MAX_TRACKED_SESSIONS: Int = 256
    }
}

/**
 * Deduplicates and coalesces `message.delta`, `message.interim`, `reasoning.delta`, and
 * `message.complete` using UTF-16 `(turn_id, segment, offset)` semantics matching `String.length`.
 */
class TurnSegmentAccumulator(
    val turnId: String,
) {
    private val segments = sortedMapOf<Int, StringBuilder>()
    private val nextOffsetBySegment = HashMap<Int, Int>()
    private val appliedOffsetsBySegment = HashMap<Int, HashSet<Int>>()
    private val reasoningBuilder = StringBuilder()

    var activeSegment: Int = 0
        private set

    fun applyDelta(
        text: String?,
        segment: Int? = null,
        offset: Int? = null,
    ): String {
        val targetSegment = segment ?: activeSegment
        if (targetSegment > activeSegment) {
            activeSegment = targetSegment
        }
        val builder = segments.getOrPut(targetSegment) { StringBuilder() }
        if (text == null) {
            // Null delta seals the current boundary cleanly without appending text.
            return renderedText()
        }

        val effectiveOffset = offset ?: nextOffsetBySegment[targetSegment] ?: builder.length
        val appliedSet = appliedOffsetsBySegment.getOrPut(targetSegment) { HashSet() }
        if (!appliedSet.add(effectiveOffset)) {
            return renderedText()
        }

        if (effectiveOffset == builder.length) {
            builder.append(text)
        } else if (effectiveOffset > builder.length) {
            builder.append(text)
        } else {
            val alreadyCoversEnd = effectiveOffset + text.length
            if (alreadyCoversEnd > builder.length) {
                val suffixStart = builder.length - effectiveOffset
                builder.append(text, suffixStart, text.length)
            }
        }
        nextOffsetBySegment[targetSegment] = maxOf(
            nextOffsetBySegment[targetSegment] ?: 0,
            effectiveOffset + text.length,
        )
        return renderedText()
    }

    /**
     * Handles `message.interim`: commits [text] if `alreadyStreamed == false` or segment empty,
     * seals the active segment, and advances `activeSegment += 1` (`offset = 0`).
     */
    fun sealInterim(
        text: String?,
        alreadyStreamed: Boolean,
        segment: Int? = null,
    ): String {
        val targetSegment = segment ?: activeSegment
        val builder = segments.getOrPut(targetSegment) { StringBuilder() }
        if (!text.isNullOrEmpty() && (!alreadyStreamed || builder.isEmpty())) {
            builder.clear()
            builder.append(text)
            nextOffsetBySegment[targetSegment] = text.length
            appliedOffsetsBySegment.getOrPut(targetSegment) { HashSet() }.add(0)
        }
        activeSegment = targetSegment + 1
        segments.getOrPut(activeSegment) { StringBuilder() }.let { }
        return renderedText()
    }

    fun appendReasoning(deltaText: String): String {
        if (deltaText.isNotEmpty()) {
            reasoningBuilder.append(deltaText)
        }
        return reasoningBuilder.toString()
    }

    fun applyComplete(finalText: String?, reasoning: String? = null): String {
        if (!reasoning.isNullOrEmpty() && reasoningBuilder.isEmpty()) {
            reasoningBuilder.append(reasoning)
        }
        if (!finalText.isNullOrEmpty()) {
            val streamed = renderedText()
            if (streamed.isEmpty() || finalText != streamed) {
                segments.clear()
                segments[0] = StringBuilder(finalText)
                activeSegment = 0
            }
        }
        return renderedText()
    }

    fun renderedText(): String {
        if (segments.isEmpty()) return ""
        return buildString {
            segments.entries.forEach { (_, sb) ->
                if (sb.isNotEmpty()) {
                    if (isNotEmpty() && !endsWith('\n') && !sb.startsWith('\n')) {
                        append("\n\n")
                    }
                    append(sb)
                }
            }
        }
    }

    fun renderedReasoning(): String = reasoningBuilder.toString()

    companion object {
        fun parseDeltaEvent(event: InboundFrame.Event): DeltaParams {
            val payload = event.payload
            val turnId = (payload["turn_id"] as? JsonPrimitive)?.contentOrNull ?: "turn-default"
            val segment = (payload["segment"] as? JsonPrimitive)?.intOrNull
            val offset = (payload["offset"] as? JsonPrimitive)?.intOrNull
            val textPrimitive = payload["text"] as? JsonPrimitive
            val text = if (textPrimitive != null && textPrimitive.isString) textPrimitive.content else null
            return DeltaParams(
                turnId = turnId,
                segment = segment,
                offset = offset,
                text = text,
            )
        }
    }

    data class DeltaParams(
        val turnId: String,
        val segment: Int?,
        val offset: Int?,
        val text: String?,
    )
}
