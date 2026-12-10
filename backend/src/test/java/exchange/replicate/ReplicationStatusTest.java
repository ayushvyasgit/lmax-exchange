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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplicationStatusTest {
    @Test
    void anEmptyPairIsInStep() {
        ReplicationStatus status = ReplicationStatus.assemble(
                new Journal().snapshot(),
                new ReplicaLog().snapshot(),
                0L,
                true
        );
        assertTrue(status.running());
        assertTrue(status.inStep());
        assertTrue(status.chainsEqual());
        assertTrue(status.prefixMatches());
        assertTrue(status.chainValid());
        assertEquals(0L, status.confirmedIndex());
        assertEquals(0L, status.primaryAppended());
        assertEquals(0L, status.lag());
        assertEquals(0, status.pending());
        assertEquals("00000000", JournalChain.hex(status.confirmedChain()));
        assertEquals("00000000", JournalChain.hex(status.primaryChain()));
        assertNull(status.lastReject());
    }

    @Test
    void anOpenRecordTheReplicaHasNotSeenIsWaiting() {
        Journal journal = new Journal();
        journal.append(enter("open"), 3L);
        ReplicationStatus status = ReplicationStatus.assemble(journal.snapshot(), new ReplicaLog().snapshot(), 0L, true);
        assertEquals(1L, status.lag());
        assertEquals(1, status.pending());
        assertFalse(status.chainsEqual());
        assertTrue(status.prefixMatches());
        assertTrue(status.inStep());
        assertEquals(journal.snapshot().chain(), status.primaryChain());
        assertEquals(JournalChain.GENESIS, status.confirmedChain());
    }

    @Test
    void aConfirmedOpenRecordIsDurableAndInStep() {
        Journal journal = new Journal();
        journal.append(enter("open"), 3L);
        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(newest(journal)));
        ReplicationStatus status = ReplicationStatus.assemble(journal.snapshot(), log.snapshot(), 0L, true);
        assertEquals(0L, status.lag());
        assertEquals(1, status.pending());
        assertTrue(status.chainsEqual());
        assertTrue(status.prefixMatches());
        assertTrue(status.inStep());
        assertEquals(1, status.retained());
        assertEquals(newest(journal).line(), status.entries().get(0).line());
    }

    @Test
    void aSealedRecordWithoutAReplicaIsBehind() {
        Journal journal = new Journal();
        journal.append(enter("rest"), 1L);
        journal.seal(JournalOutcome.applied(4L, "NEW", 1L, List.of(), null, "BTC-USD"));
        ReplicationStatus status = ReplicationStatus.assemble(journal.snapshot(), new ReplicaLog().snapshot(), 2L, true);
        assertEquals(1L, status.lag());
        assertEquals(0, status.pending());
        assertFalse(status.inStep());
        assertTrue(status.prefixMatches());
        assertEquals(2L, status.abandoned());
    }

    @Test
    void aSealedPrefixThatWasConfirmedIsInStep() {
        Journal journal = new Journal();
        journal.append(enter("rest"), 1L);
        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(newest(journal)));
        journal.seal(JournalOutcome.applied(4L, "NEW", 1L, List.of(), null, "BTC-USD"));
        journal.append(enter("take"), 2L);
        log.confirm(ReplicaFrame.copy(newest(journal)));
        journal.seal(JournalOutcome.applied(5L, "FILLED", 2L, List.of(1L), null, "BTC-USD"));

        ReplicationStatus status = ReplicationStatus.assemble(journal.snapshot(), log.snapshot(), 0L, true);
        assertEquals(2L, status.confirmedIndex());
        assertEquals(2L, status.primaryAppended());
        assertEquals(0L, status.lag());
        assertTrue(status.inStep());
        assertTrue(status.chainsEqual());
        assertTrue(status.prefixMatches());
        assertEquals(2, status.entries().size());
    }

    @Test
    void bytesThatDisagreeAreNotAMatchingPrefix() {
        Journal left = new Journal();
        Journal right = new Journal();
        left.append(enter("left"), 0L);
        right.append(enter("right"), 0L);
        ReplicaLog log = new ReplicaLog();
        log.confirm(ReplicaFrame.copy(newest(left)));
        left.seal(JournalOutcome.applied(1L, "NEW", 1L, List.of(), null, "BTC-USD"));
        right.seal(JournalOutcome.applied(1L, "NEW", 1L, List.of(), null, "BTC-USD"));

        ReplicationStatus status = ReplicationStatus.assemble(right.snapshot(), log.snapshot(), 0L, true);
        assertFalse(status.prefixMatches());
        assertFalse(status.inStep());
        assertFalse(status.chainsEqual());
        assertEquals(0L, status.lag());
    }

    @Test
    void aStoppedReplicaCanStillDescribeAMatchingPrefix() {
        ReplicationStatus status = ReplicationStatus.assemble(
                new Journal().snapshot(),
                new ReplicaLog().snapshot(),
                0L,
                false
        );
        assertFalse(status.running());
        assertTrue(status.inStep());
    }

    private static JournalRecord newest(Journal journal) {
        List<JournalRecord> entries = journal.snapshot().entries();
        return entries.get(entries.size() - 1);
    }

    private static IngressEvent enter(String clientOrderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(0L);
        event.enter(new NewOrder(
                "BTC-USD",
                Side.SELL,
                OrderType.LIMIT,
                TimeInForce.GTC,
                6_500_000L,
                2,
                clientOrderId,
                "DESK"
        ));
        return event;
    }
}
