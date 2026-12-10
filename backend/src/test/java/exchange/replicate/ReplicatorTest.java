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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplicatorTest {
    @Test
    void theReplicaThreadConfirmsTheLineBeforeTheCallerReturns() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Replicator replicator = Replicator.create(frame -> {
            entered.countDown();
            if (!release.await(3, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new ReplicaRejectException(ReplicaReject.CLOSED, "pause timed out");
            }
        });
        replicator.start();
        Journal journal = new Journal();
        journal.append(enter("maker"), 4L);
        JournalRecord record = newest(journal);
        AtomicBoolean returned = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                replicator.replicate(record);
                returned.set(true);
            } catch (RuntimeException ex) {
                failure.set(ex);
            }
        });
        try {
            caller.start();
            assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(returned.get());
            ReplicationStatus waiting = replicator.status(journal.snapshot());
            assertEquals(0L, waiting.confirmedIndex());
            assertEquals(1L, waiting.lag());
            assertTrue(waiting.inStep());
            assertTrue(waiting.running());
            release.countDown();
            caller.join(3_000);
            assertFalse(caller.isAlive());
            assertTrue(failure.get() == null, String.valueOf(failure.get()));
            assertTrue(returned.get());
            ReplicationStatus confirmed = replicator.status(journal.snapshot());
            assertEquals(1L, confirmed.confirmedIndex());
            assertEquals(record.chain(), confirmed.confirmedChain());
            assertTrue(confirmed.inStep());
            assertTrue(confirmed.chainsEqual());
            assertEquals(record.line(), confirmed.entries().get(0).line());
        } finally {
            release.countDown();
            replicator.close();
            caller.join(3_000);
        }
    }

    @Test
    void aStreamOfLinesKeepsTheReplicaOnThePrimaryChain() throws Exception {
        Replicator replicator = Replicator.create();
        replicator.start();
        try {
            Journal journal = new Journal();
            for (int i = 1; i <= 30; i++) {
                if (journal.snapshot().pending() > 0) {
                    journal.seal(JournalOutcome.applied(i - 1L, "NEW", i - 1L, List.of(), null, "BTC-USD"));
                }
                journal.append(enter("id-" + i), i);
                replicator.replicate(newest(journal));
            }
            journal.seal(JournalOutcome.applied(30L, "NEW", 30L, List.of(), null, "BTC-USD"));
            ReplicationStatus status = replicator.status(journal.snapshot());
            assertEquals(30L, status.confirmedIndex());
            assertEquals(30L, status.primaryAppended());
            assertEquals(0L, status.lag());
            assertEquals(0, status.pending());
            assertTrue(status.inStep());
            assertTrue(status.prefixMatches());
            assertTrue(status.chainsEqual());
            assertEquals(0L, status.rejected());
            assertEquals(journal.snapshot().chain(), status.confirmedChain());
        } finally {
            replicator.close();
            assertFalse(replicator.status(new Journal().snapshot()).running());
        }
    }

    @Test
    void aBadChecksumIsRefusedOnceAndTheCursorStaysPut() throws Exception {
        Replicator replicator = Replicator.create();
        replicator.start();
        try {
            String line = "CANCEL 4";
            int checksum = JournalChain.link(JournalChain.GENESIS, line);
            ReplicaFrame bad = new ReplicaFrame(1L, 2L, JournalChain.GENESIS, checksum ^ 0xff, line);
            ReplicationException error = assertThrows(ReplicationException.class, () -> replicator.replicate(bad));
            assertEquals(ReplicaReject.CHECKSUM, error.reason());
            assertEquals(1L, error.index());
            assertTrue(error.getMessage().contains(JournalChain.hex(checksum)));

            ReplicationStatus status = replicator.status(new Journal().snapshot());
            assertEquals(0L, status.confirmedIndex());
            assertEquals(1L, status.rejected());
            assertEquals(ReplicaReject.CHECKSUM, status.lastReject());
            assertTrue(status.entries().isEmpty());
            assertTrue(status.inStep());

            ReplicaFrame good = new ReplicaFrame(1L, 2L, JournalChain.GENESIS, checksum, line);
            replicator.replicate(good);
            assertEquals(1L, replicator.status(new Journal().snapshot()).confirmedIndex());
            assertEquals(1L, replicator.status(new Journal().snapshot()).rejected());
        } finally {
            replicator.close();
        }
    }

    @Test
    void aPauseThatRefusesDoesNotStoreTheLine() throws Exception {
        Replicator replicator = Replicator.create(frame -> {
            throw new ReplicaRejectException(ReplicaReject.LINK, "backup diverged");
        });
        replicator.start();
        try {
            Journal journal = new Journal();
            journal.append(enter("nope"), 0L);
            ReplicationException error = assertThrows(
                    ReplicationException.class,
                    () -> replicator.replicate(newest(journal))
            );
            assertEquals(ReplicaReject.LINK, error.reason());
            assertTrue(error.getMessage().contains("backup diverged"));
            ReplicationStatus status = replicator.status(journal.snapshot());
            assertEquals(0L, status.confirmedIndex());
            assertEquals(1L, status.lag());
            assertEquals(1L, status.rejected());
            assertEquals(ReplicaReject.LINK, status.lastReject());
            assertTrue(status.entries().isEmpty());
            assertTrue(status.inStep());
            assertFalse(status.chainsEqual());
        } finally {
            replicator.close();
        }
    }

    @Test
    void anUnexpectedPauseFailureIsAFault() throws Exception {
        Replicator replicator = Replicator.create(frame -> {
            throw new IllegalStateException("disk full");
        });
        replicator.start();
        try {
            ReplicationException error = assertThrows(
                    ReplicationException.class,
                    () -> replicator.replicate(new ReplicaFrame(1L, 0L, 0, 0, "CANCEL 1"))
            );
            assertEquals(ReplicaReject.FAULT, error.reason());
            assertTrue(error.getMessage().contains("disk full"));
            assertEquals(1L, replicator.status(new Journal().snapshot()).rejected());
        } finally {
            replicator.close();
        }
    }

    @Test
    void closingUnblocksTheCallerAndASecondCloseIsQuiet() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        Replicator replicator = Replicator.create(frame -> {
            entered.countDown();
            Thread.sleep(60_000);
        });
        replicator.start();
        Journal journal = new Journal();
        journal.append(enter("blocked"), 1L);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                replicator.replicate(newest(journal));
            } catch (RuntimeException ex) {
                failure.set(ex);
            }
        });
        caller.start();
        assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS));
        replicator.close();
        caller.join(3_000);
        assertFalse(caller.isAlive());
        assertTrue(failure.get() instanceof ReplicationException);
        ReplicationException error = (ReplicationException) failure.get();
        assertEquals(ReplicaReject.CLOSED, error.reason());
        ReplicationStatus status = replicator.status(new Journal().snapshot());
        assertFalse(status.running());
        assertEquals(0L, status.confirmedIndex());
        assertEquals(1L, status.rejected());
        replicator.close();
    }

    @Test
    void aReplicatorThatHasNotStartedRejectsAndCannotStartTwice() {
        Replicator replicator = Replicator.create();
        Journal journal = new Journal();
        journal.append(enter("early"), 0L);
        ReplicationException error = assertThrows(
                ReplicationException.class,
                () -> replicator.replicate(newest(journal))
        );
        assertEquals(ReplicaReject.CLOSED, error.reason());
        assertFalse(replicator.status(journal.snapshot()).running());
        replicator.start();
        try {
            assertThrows(IllegalStateException.class, replicator::start);
            replicator.noteAbandoned();
            assertEquals(1L, replicator.status(journal.snapshot()).abandoned());
        } finally {
            replicator.close();
        }
    }

    private static JournalRecord newest(Journal journal) {
        List<JournalRecord> entries = journal.snapshot().entries();
        return entries.get(entries.size() - 1);
    }

    private static IngressEvent enter(String clientOrderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(0L);
        event.enter(new NewOrder(
                "ETH-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                350_000L,
                1,
                clientOrderId,
                "TAKER"
        ));
        return event;
    }
}
