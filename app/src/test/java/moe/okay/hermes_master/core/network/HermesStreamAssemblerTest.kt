package moe.okay.hermes_master.core.network

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.InboundFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HermesStreamAssemblerTest {
    @Test
    fun turnSegmentAccumulator_dedupsUtf16SurrogatePairsAndAdvancesInterimSegment() {
        val acc = TurnSegmentAccumulator(turnId = "turn-1")

        // Surrogate pair emoji has UTF-16 length 2, matching Python _utf16_len and Kotlin String.length
        val prefix = "Hi \uD83D\uDE80 "
        assertEquals(6, prefix.length)

        acc.applyDelta(text = prefix, segment = 0, offset = 0)
        // Replay at identical (segment=0, offset=0) must not duplicate
        acc.applyDelta(text = prefix, segment = 0, offset = 0)
        acc.applyDelta(text = "world", segment = 0, offset = 6)
        assertEquals("Hi \uD83D\uDE80 world", acc.renderedText())

        // Seal interim before tool call and advance to segment 1
        acc.sealInterim(text = "Hi \uD83D\uDE80 world", alreadyStreamed = true, segment = 0)
        assertEquals(1, acc.activeSegment)

        acc.applyDelta(text = "Done.", segment = 1, offset = 0)
        // Null delta seals cleanly without altering content
        acc.applyDelta(text = null, segment = 1, offset = null)
        assertEquals("Hi \uD83D\uDE80 world\n\nDone.", acc.renderedText())
    }

    @Test
    fun replayHold_parksAndOrdersWithoutDuplicates() {
        val assembler = HermesStreamAssembler()
        val liveEarly = InboundFrame.Event("message.delta", sessionId = "s1", seq = 5L)
        assertNotNull(assembler.onInboundEvent(liveEarly))

        assembler.installReplayHold("s1")
        // Inbound live frame arrives while replayHold is active -> parked
        val liveDuringHold = InboundFrame.Event("message.delta", sessionId = "s1", seq = 8L)
        assertNull(assembler.onInboundEvent(liveDuringHold))

        val replayed = listOf(
            InboundFrame.Event("message.delta", sessionId = "s1", seq = 5L), // duplicate of lastSeen
            InboundFrame.Event("message.delta", sessionId = "s1", seq = 6L),
            InboundFrame.Event("message.delta", sessionId = "s1", seq = 7L),
        )
        val drained = assembler.releaseReplayHold(
            sessionId = "s1",
            replayedEvents = replayed,
            snapshotRequired = false,
            replayEpoch = "ep-1",
        )
        assertEquals(listOf(6L, 7L, 8L), drained.map { it.seq })
        assertEquals(8L, assembler.getLastSeenSeq("s1"))
    }

    @Test
    fun replayHold_emitsReplayGapOnSnapshotRequired() {
        val assembler = HermesStreamAssembler()
        assembler.installReplayHold("s1")
        assembler.onInboundEvent(InboundFrame.Event("message.delta", sessionId = "s1", seq = 40L))

        val drained = assembler.releaseReplayHold(
            sessionId = "s1",
            replayedEvents = emptyList(),
            snapshotRequired = true,
            replayEpoch = "ep-2",
        )
        assertEquals(1, drained.size)
        assertEquals("session.replay_gap", drained.first().type)
        assertEquals("s1", drained.first().sessionId)
    }

    @Test
    fun lruWatermarkTable_capsAt256Sessions() {
        val assembler = HermesStreamAssembler(maxTrackedSessions = 256)
        for (i in 1..270) {
            assembler.updateSessionWatermark("sid-$i", seq = i.toLong())
        }
        assertEquals(256, assembler.watermarkSnapshot().size)
        assertNull(assembler.getLastSeenSeq("sid-1"))
        assertEquals(270L, assembler.getLastSeenSeq("sid-270"))
    }
}
