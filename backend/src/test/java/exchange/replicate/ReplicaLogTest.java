package exchange.replicate;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.ingress.IngressEvent;
import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalOutcome;
import exchange.journal.JournalRecord;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplicaLogTest {
    @Test
    void anEmptyReplicaHasAGenesisChain() {
        ReplicaLog log = new ReplicaLog(4);
        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(0L, snapshot.confirmed());
        assertEquals(0, snapshot.retained());
        assertEquals(0L, snapshot.dropped());
        assertEquals(0L, snapshot.bytes());
        assertEquals(0L, snapshot.rejected());
        assertNull(snapshot.lastReject());
        assertEquals(JournalChain.GENESIS, snapshot.chain());
        assertEquals("00000000", JournalChain.hex(snapshot.chain()));
        assertTrue(snapshot.chainValid());
        assertTrue(snapshot.entries().isEmpty());
        assertTrue(snapshot.linesMatch(new Journal(4).snapshot()));
    }

    @Test
    void aConfirmedLineRecomputesTheChecksumFromTheBytes() {
        Journal journal = new Journal();
        journal.append(enter(7L, "maker"), 7L);
        JournalRecord primary = newest(journal);
        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(primary));

        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(1L, snapshot.confirmed());
        assertEquals(1, snapshot.retained());
        assertEquals(primary.chain(), snapshot.chain());
        assertEquals(JournalChain.link(JournalChain.GENESIS, primary.line()), snapshot.chain());
        ReplicaRecord copy = snapshot.entries().get(0);
        assertEquals(primary.line(), copy.line());
        assertEquals(primary.ringSequence(), copy.ringSequence());
        assertEquals(primary.previousChain(), copy.previousChain());
        assertEquals(primary.line().getBytes(StandardCharsets.UTF_8).length, copy.bytes());
        assertEquals(copy.bytes(), snapshot.bytes());
        assertTrue(snapshot.chainValid());
        assertTrue(snapshot.linesMatch(journal.snapshot()));
        assertEquals(primary.line(), snapshot.find(1L).line());
        assertNull(snapshot.find(2L));
    }

    @Test
    void theSecondLineLinksFromTheFirst() {
        Journal journal = new Journal();
        journal.append(enter(1L, "one"), 1L);
        JournalRecord first = newest(journal);
        journal.seal(JournalOutcome.applied(1L, "NEW", 1L, List.of(), null, "BTC-USD"));
        journal.append(cancel(2L, 1L), 2L);
        JournalRecord second = newest(journal);

        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(first));
        log.confirm(ReplicaFrame.copy(second));

        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(2L, snapshot.confirmed());
        assertEquals(second.chain(), snapshot.chain());
        assertEquals(first.chain(), snapshot.entries().get(1).previousChain());
        assertEquals(second.line(), snapshot.entries().get(1).line());
        assertTrue(second.line().startsWith("CANCEL "));
        assertTrue(snapshot.linesMatch(journal.snapshot()));
        assertEquals(snapshot.entries().get(0).bytes() + snapshot.entries().get(1).bytes(), snapshot.bytes());
    }

    @Test
    void aBadChecksumDoesNotAdvanceTheCursor() {
        Journal journal = new Journal();
        journal.append(enter(0L, "maker"), 0L);
        JournalRecord primary = newest(journal);
        ReplicaFrame bad = new ReplicaFrame(
                primary.index(),
                primary.ringSequence(),
                primary.previousChain(),
                primary.chain() ^ 0xff,
                primary.line()
        );
        ReplicaLog log = new ReplicaLog();
        ReplicaRejectException error = assertThrows(ReplicaRejectException.class, () -> log.confirm(bad));
        assertEquals(ReplicaReject.CHECKSUM, error.reason());
        assertTrue(error.getMessage().contains(JournalChain.hex(primary.chain())));

        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(0L, snapshot.confirmed());
        assertEquals(JournalChain.GENESIS, snapshot.chain());
        assertEquals(1L, snapshot.rejected());
        assertEquals(ReplicaReject.CHECKSUM, snapshot.lastReject());
        assertEquals(1L, snapshot.lastRejectIndex());
        assertTrue(snapshot.entries().isEmpty());
        assertTrue(snapshot.chainValid());

        log.confirm(ReplicaFrame.copy(primary));
        assertEquals(1L, log.snapshot().confirmed());
        assertEquals(1L, log.snapshot().rejected());
        assertTrue(log.snapshot().linesMatch(journal.snapshot()));
    }

    @Test
    void aGapADuplicateAndABrokenLinkAreRefused() {
        ReplicaLog log = new ReplicaLog();
        JournalRecord first = open(enter(0L, "one"));
        log.confirm(ReplicaFrame.copy(first));

        ReplicaFrame gap = shifted(first, 3L);
        ReplicaRejectException skipped = assertThrows(ReplicaRejectException.class, () -> log.confirm(gap));
        assertEquals(ReplicaReject.GAP, skipped.reason());

        ReplicaRejectException again = assertThrows(ReplicaRejectException.class, () -> log.confirm(ReplicaFrame.copy(first)));
        assertEquals(ReplicaReject.DUPLICATE, again.reason());

        ReplicaFrame relinked = new ReplicaFrame(2L, 1L, first.chain() ^ 0x1, first.chain(), "CANCEL 1");
        ReplicaRejectException link = assertThrows(ReplicaRejectException.class, () -> log.confirm(relinked));
        assertEquals(ReplicaReject.LINK, link.reason());

        assertEquals(1L, log.snapshot().confirmed());
        assertEquals(3L, log.snapshot().rejected());
        assertEquals(ReplicaReject.LINK, log.snapshot().lastReject());
        assertEquals(first.chain(), log.snapshot().chain());
    }

    @Test
    void aBlankBrokenOrHugeLineIsMalformed() {
        ReplicaLog log = new ReplicaLog();
        assertEquals(ReplicaReject.MALFORMED, refuse(log, new ReplicaFrame(1L, 0L, 0, 0, " ")).reason());
        assertEquals(ReplicaReject.MALFORMED, refuse(log, new ReplicaFrame(1L, 0L, 0, 0, "")).reason());
        assertEquals(ReplicaReject.MALFORMED, refuse(log, new ReplicaFrame(1L, 0L, 0, 0, "ENTER\nNEXT")).reason());
        assertEquals(ReplicaReject.MALFORMED, refuse(log, new ReplicaFrame(1L, 0L, 0, 0, "ENTER\rNEXT")).reason());
        String huge = "A".repeat(ReplicaLog.MAX_LINE + 1);
        assertEquals(ReplicaReject.MALFORMED, refuse(log, new ReplicaFrame(1L, 0L, 0, 0, huge)).reason());
        assertEquals(0L, log.snapshot().confirmed());
        assertEquals(5L, log.snapshot().rejected());
        assertEquals("line is too long", log.snapshot().lastRejectDetail());

        String boundary = "B".repeat(ReplicaLog.MAX_LINE);
        int chain = JournalChain.link(JournalChain.GENESIS, boundary);
        log.confirm(new ReplicaFrame(1L, 4L, JournalChain.GENESIS, chain, boundary));
        assertEquals(1L, log.snapshot().confirmed());
        assertEquals(ReplicaLog.MAX_LINE, log.snapshot().bytes());
    }

    @Test
    void multibyteLinesCountUtf8Bytes() {
        String line = "ENTER café";
        int chain = JournalChain.link(JournalChain.GENESIS, line);
        ReplicaLog log = new ReplicaLog();
        log.confirm(new ReplicaFrame(1L, 0L, JournalChain.GENESIS, chain, line));
        int expected = line.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(expected > line.length());
        assertEquals(expected, log.snapshot().bytes());
        assertEquals(expected, log.snapshot().entries().get(0).bytes());
    }

    @Test
    void theWindowDropsTheOldestLineAndKeepsTheChain() {
        ReplicaLog log = new ReplicaLog(2);
        Journal journal = new Journal(2);
        int previous = JournalChain.GENESIS;
        for (int i = 1; i <= 3; i++) {
            if (journal.snapshot().pending() > 0) {
                journal.seal(JournalOutcome.applied(i - 1, "NEW", i - 1, List.of(), null, "BTC-USD"));
            }
            journal.append(enter(i, "id-" + i), i);
            JournalRecord record = newest(journal);
            assertEquals(previous, record.previousChain());
            log.confirm(ReplicaFrame.copy(record));
            previous = record.chain();
        }
        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(3L, snapshot.confirmed());
        assertEquals(2, snapshot.retained());
        assertEquals(1L, snapshot.dropped());
        assertEquals(2L, snapshot.entries().get(0).index());
        assertEquals(3L, snapshot.entries().get(1).index());
        assertEquals(previous, snapshot.chain());
        assertTrue(snapshot.chainValid());
        assertNotGenesis(snapshot.entries().get(0).previousChain());
        assertTrue(snapshot.linesMatch(journal.snapshot()));
        int kept = snapshot.entries().get(0).bytes() + snapshot.entries().get(1).bytes();
        assertTrue(snapshot.bytes() > kept);
    }

    @Test
    void aDifferentPrimaryLineDoesNotMatch() {
        Journal left = new Journal();
        Journal right = new Journal();
        left.append(enter(0L, "left"), 0L);
        right.append(enter(0L, "right"), 0L);
        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(newest(left)));
        assertTrue(log.snapshot().linesMatch(left.snapshot()));
        assertFalse(log.snapshot().linesMatch(right.snapshot()));
    }

    @Test
    void releasingTheNewestLineRestoresThePreviousChain() {
        Journal journal = new Journal();
        journal.append(enter(1L, "one"), 1L);
        JournalRecord first = newest(journal);
        journal.seal(JournalOutcome.applied(1L, "NEW", 1L, List.of(), null, "BTC-USD"));
        journal.append(enter(2L, "two"), 2L);
        JournalRecord second = newest(journal);

        ReplicaLog log = new ReplicaLog(4);
        log.confirm(ReplicaFrame.copy(first));
        log.confirm(ReplicaFrame.copy(second));
        long before = log.snapshot().bytes();
        log.release(2L);

        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(1L, snapshot.confirmed());
        assertEquals(1, snapshot.retained());
        assertEquals(0L, snapshot.dropped());
        assertEquals(first.chain(), snapshot.chain());
        assertEquals(first.line(), snapshot.entries().get(0).line());
        assertEquals(first.previousChain(), snapshot.entries().get(0).previousChain());
        assertEquals(before - second.line().getBytes(StandardCharsets.UTF_8).length, snapshot.bytes());
        assertEquals(0L, snapshot.rejected());
        assertTrue(snapshot.chainValid());
        journal.abandon();
        assertTrue(snapshot.linesMatch(journal.snapshot()));

        log.confirm(ReplicaFrame.copy(second));
        assertEquals(2L, log.snapshot().confirmed());
        assertEquals(second.chain(), log.snapshot().chain());
        assertTrue(log.snapshot().chainValid());
    }

    @Test
    void releasingTheOnlyLineReturnsToGenesis() {
        Journal journal = new Journal();
        journal.append(enter(1L, "only"), 1L);
        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(newest(journal)));
        log.release(1L);

        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(0L, snapshot.confirmed());
        assertEquals(0, snapshot.retained());
        assertEquals(0L, snapshot.bytes());
        assertEquals(JournalChain.GENESIS, snapshot.chain());
        assertTrue(snapshot.entries().isEmpty());
        assertTrue(snapshot.chainValid());
        assertTrue(snapshot.linesMatch(new Journal().snapshot()));
        assertThrows(IllegalStateException.class, () -> log.release(1L));
        assertEquals(0L, log.snapshot().confirmed());
    }

    @Test
    void aReleaseOfAnOlderIndexLeavesTheCursor() {
        Journal journal = new Journal();
        journal.append(enter(1L, "one"), 1L);
        JournalRecord first = newest(journal);
        journal.seal(JournalOutcome.applied(1L, "NEW", 1L, List.of(), null, "BTC-USD"));
        journal.append(enter(2L, "two"), 2L);
        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(first));
        log.confirm(ReplicaFrame.copy(newest(journal)));
        ReplicaLog.Snapshot before = log.snapshot();

        assertThrows(IllegalStateException.class, () -> log.release(1L));
        assertThrows(IllegalStateException.class, () -> log.release(3L));
        assertThrows(IllegalStateException.class, () -> new ReplicaLog().release(1L));

        assertEquals(before.confirmed(), log.snapshot().confirmed());
        assertEquals(before.chain(), log.snapshot().chain());
        assertEquals(before.bytes(), log.snapshot().bytes());
        assertEquals(before.entries(), log.snapshot().entries());
        assertTrue(log.snapshot().chainValid());
    }

    @Test
    void releasingAWrappedCursorKeepsTheOlderRetainedLine() {
        Journal journal = new Journal();
        JournalRecord[] records = new JournalRecord[3];
        for (int i = 1; i <= 3; i++) {
            if (journal.snapshot().pending() > 0) {
                journal.seal(JournalOutcome.applied(i - 1L, "NEW", i - 1L, List.of(), null, "BTC-USD"));
            }
            journal.append(enter(i, "id-" + i), i);
            records[i - 1] = newest(journal);
        }
        ReplicaLog log = new ReplicaLog(2);
        for (JournalRecord record : records) {
            log.confirm(ReplicaFrame.copy(record));
        }
        assertEquals(2, log.snapshot().retained());
        assertEquals(2L, log.snapshot().entries().get(0).index());
        int droppedBytes = records[0].line().getBytes(StandardCharsets.UTF_8).length;
        int newestBytes = records[2].line().getBytes(StandardCharsets.UTF_8).length;

        log.release(3L);

        ReplicaLog.Snapshot snapshot = log.snapshot();
        assertEquals(2L, snapshot.confirmed());
        assertEquals(1, snapshot.retained());
        assertEquals(1L, snapshot.dropped());
        assertEquals(2L, snapshot.entries().get(0).index());
        assertEquals(records[1].line(), snapshot.entries().get(0).line());
        assertEquals(records[1].chain(), snapshot.chain());
        assertEquals(droppedBytes + records[1].line().getBytes(StandardCharsets.UTF_8).length, snapshot.bytes());
        assertTrue(snapshot.bytes() > snapshot.entries().get(0).bytes());
        assertNotEquals(newestBytes, snapshot.bytes());
        assertTrue(snapshot.chainValid());
    }

    @Test
    void theFrameRejectsAMissingLineAndABadIndex() {
        assertThrows(IllegalArgumentException.class, () -> new ReplicaFrame(0L, 0L, 0, 0, "CANCEL 1"));
        assertThrows(IllegalArgumentException.class, () -> new ReplicaFrame(1L, -1L, 0, 0, "CANCEL 1"));
        assertThrows(IllegalArgumentException.class, () -> new ReplicaFrame(1L, 0L, 0, 0, null));
        assertThrows(NullPointerException.class, () -> ReplicaFrame.copy(null));
        assertThrows(IllegalArgumentException.class, () -> new ReplicaLog(0));
    }

    private static void assertNotGenesis(int chain) {
        assertTrue(chain != JournalChain.GENESIS);
    }

    private static ReplicaRejectException refuse(ReplicaLog log, ReplicaFrame frame) {
        return assertThrows(ReplicaRejectException.class, () -> log.confirm(frame));
    }

    private static ReplicaFrame shifted(JournalRecord record, long index) {
        return new ReplicaFrame(index, record.ringSequence(), record.previousChain(), record.chain(), record.line());
    }

    private static JournalRecord open(IngressEvent event) {
        Journal journal = new Journal();
        journal.append(event, event.sequence());
        return newest(journal);
    }

    private static JournalRecord newest(Journal journal) {
        List<JournalRecord> entries = journal.snapshot().entries();
        return entries.get(entries.size() - 1);
    }

    private static IngressEvent enter(long sequence, String clientOrderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(sequence);
        event.enter(new NewOrder(
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                6_500_000L,
                1,
                clientOrderId,
                "DESK"
        ));
        return event;
    }

    private static IngressEvent cancel(long sequence, long orderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(sequence);
        event.cancel(orderId);
        return event;
    }
}
