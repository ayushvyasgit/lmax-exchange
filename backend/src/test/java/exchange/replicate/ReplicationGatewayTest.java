package exchange.replicate;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.EngineGateway;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplicationGatewayTest {
    @Test
    void theBookDoesNotChangeUntilTheReplicaConfirms() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Replicator replicator = Replicator.create(frame -> {
            entered.countDown();
            if (!release.await(3, TimeUnit.SECONDS)) {
                throw new ReplicaRejectException(ReplicaReject.CLOSED, "pause timed out");
            }
        });
        MatchingEngine engine = MatchingEngine.withDefaults();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (EngineGateway gateway = new EngineGateway(engine, 32, List.of(), replicator)) {
            Future<MatchResult> pending = pool.submit(() -> gateway.submit(limit(Side.BUY, "100.00", 1, "wait")));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            assertEquals(0, engine.depth("BTC-USD", 5).bids().size());
            Journal.Snapshot open = gateway.journalSnapshot();
            assertEquals(1L, open.appended());
            assertEquals(1, open.pending());
            assertTrue(open.entries().get(0).open());
            ReplicationStatus waiting = gateway.replicationStatus();
            assertEquals(0L, waiting.confirmedIndex());
            assertEquals(1L, waiting.lag());
            assertTrue(waiting.inStep());
            assertFalse(waiting.chainsEqual());
            assertTrue(waiting.running());
            release.countDown();
            MatchResult result = pending.get(3, TimeUnit.SECONDS);
            assertEquals("NEW", result.order().status().name());
            assertEquals(1, engine.depth("BTC-USD", 5).bids().size());
            ReplicationStatus done = gateway.replicationStatus();
            assertEquals(1L, done.confirmedIndex());
            assertEquals(0L, done.lag());
            assertTrue(done.inStep());
            assertTrue(done.chainsEqual());
            assertTrue(done.prefixMatches());
            assertEquals(0, gateway.journalSnapshot().pending());
            assertTrue(gateway.replayJournal().agrees());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void aReplicaRejectAbandonsTheLineAndLeavesTheBook() {
        AtomicInteger calls = new AtomicInteger();
        Replicator replicator = Replicator.create(frame -> {
            if (calls.getAndIncrement() == 0) {
                throw new ReplicaRejectException(ReplicaReject.CHECKSUM, "copy disagreed");
            }
        });
        MatchingEngine engine = MatchingEngine.withDefaults();
        try (EngineGateway gateway = new EngineGateway(engine, 16, List.of(), replicator)) {
            ReplicationException error = assertThrows(
                    ReplicationException.class,
                    () -> gateway.submit(limit(Side.BUY, "100.00", 1, "bad"))
            );
            assertEquals(ReplicaReject.CHECKSUM, error.reason());
            assertTrue(error.getMessage().contains("copy disagreed"));
            assertEquals(0, engine.depth("BTC-USD", 5).bids().size());
            assertEquals(0L, gateway.journalSnapshot().appended());
            assertEquals(JournalChain.GENESIS, gateway.journalSnapshot().chain());
            ReplicationStatus refused = gateway.replicationStatus();
            assertEquals(0L, refused.confirmedIndex());
            assertEquals(1L, refused.rejected());
            assertEquals(1L, refused.abandoned());
            assertEquals(ReplicaReject.CHECKSUM, refused.lastReject());
            assertTrue(refused.inStep());
            assertTrue(gateway.replayJournal().agrees());

            MatchResult accepted = gateway.submit(limit(Side.BUY, "100.00", 1, "good"));
            assertEquals(1L, accepted.order().id());
            assertEquals(1, engine.depth("BTC-USD", 5).bids().size());
            assertEquals(1L, gateway.journalSnapshot().appended());
            assertEquals(1L, gateway.journalSnapshot().entries().get(0).index());
            assertEquals("good", gateway.journalSnapshot().entries().get(0).order().clientOrderId());
            ReplicationStatus recovered = gateway.replicationStatus();
            assertEquals(1L, recovered.confirmedIndex());
            assertEquals(1L, recovered.rejected());
            assertEquals(1L, recovered.abandoned());
            assertTrue(recovered.inStep());
            assertTrue(recovered.prefixMatches());
            assertTrue(gateway.replayJournal().agrees());
        }
    }

    @Test
    void aHandlerAheadOfTheJournalIsNotReplicated() {
        IngressHandler halt = (event, sequence) -> {
            if (event.kind() == IngressEvent.Kind.ENTER) {
                throw new IllegalStateException("halted before the journal");
            }
        };
        try (EngineGateway gateway = new EngineGateway(MatchingEngine.withDefaults(), 8, List.of(halt))) {
            IllegalStateException error = assertThrows(
                    IllegalStateException.class,
                    () -> gateway.submit(limit(Side.BUY, "100.00", 1, "halted"))
            );
            assertEquals("halted before the journal", error.getMessage());
            assertEquals(0L, gateway.journalSnapshot().appended());
            ReplicationStatus status = gateway.replicationStatus();
            assertEquals(0L, status.confirmedIndex());
            assertEquals(0L, status.rejected());
            assertEquals(0L, status.abandoned());
            assertTrue(status.inStep());
        }
    }

    @Test
    void readsAreNotReplicatedAndTheStatusDoesNotEnterTheRing() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.execute(engine -> engine.depth("BTC-USD", 5));
            assertEquals(0L, gateway.journalSnapshot().appended());
            assertEquals(0L, gateway.replicationStatus().confirmedIndex());
            long processed = gateway.status().processed();
            long applied = gateway.status().applied();
            assertTrue(applied >= 1);
            for (int i = 0; i < 20; i++) {
                gateway.replicationStatus();
                gateway.journalSnapshot();
            }
            assertEquals(processed, gateway.status().processed());
            assertEquals(applied, gateway.status().applied());
        }
    }

    @Test
    void tradesCancelsAndFaultsStayOnBothChains() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.submit(limit(Side.SELL, "100.00", 2, "maker"));
            MatchResult take = gateway.submit(limit(Side.BUY, "100.00", 2, "taker"));
            assertEquals(1, take.trades().size());
            MatchResult resting = gateway.submit(limit(Side.BUY, "99.00", 1, "rest"));
            gateway.cancel(resting.order().id());
            assertThrows(MatchingException.class, () -> gateway.submit(limit(Side.SELL, "100.00", 1, "maker")));
            assertThrows(MatchingException.class, () -> gateway.cancel(50));

            Journal.Snapshot journal = gateway.journalSnapshot();
            ReplicationStatus status = gateway.replicationStatus();
            assertEquals(journal.appended(), status.confirmedIndex());
            assertEquals(0L, status.lag());
            assertEquals(0L, status.rejected());
            assertEquals(0L, status.abandoned());
            assertTrue(status.inStep());
            assertTrue(status.chainsEqual());
            assertTrue(status.prefixMatches());
            assertEquals(journal.chain(), status.confirmedChain());
            for (JournalRecord record : journal.entries()) {
                ReplicaRecord copy = status.entries().stream()
                        .filter(candidate -> candidate.index() == record.index())
                        .findFirst()
                        .orElseThrow();
                assertEquals(record.line(), copy.line());
                assertEquals(record.chain(), copy.chain());
                assertEquals(record.previousChain(), copy.previousChain());
            }
            assertTrue(gateway.replayJournal().agrees(), gateway.replayJournal().mismatches().toString());
        }
    }

    @Test
    void closingTheGatewayUnblocksACommandWaitingOnTheReplica() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        Replicator replicator = Replicator.create(frame -> {
            entered.countDown();
            Thread.sleep(60_000);
        });
        MatchingEngine engine = MatchingEngine.withDefaults();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        EngineGateway gateway = new EngineGateway(engine, 16, List.of(), replicator);
        try {
            Future<?> pending = pool.submit(() -> gateway.submit(limit(Side.SELL, "101.00", 1, "stuck")));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            assertEquals(0, engine.depth("BTC-USD", 5).asks().size());
            gateway.close();
            ExecutionException error = assertThrows(ExecutionException.class, () -> pending.get(3, TimeUnit.SECONDS));
            assertTrue(error.getCause() instanceof ReplicationException);
            assertEquals(ReplicaReject.CLOSED, ((ReplicationException) error.getCause()).reason());
            assertEquals(0L, gateway.journalSnapshot().appended());
            assertEquals(0, engine.depth("BTC-USD", 5).asks().size());
            assertEquals(0L, gateway.replicationStatus().confirmedIndex());
        } finally {
            pool.shutdownNow();
            gateway.close();
        }
    }

    @Test
    void concurrentProducersStayInOrderOnTheReplica() throws Exception {
        try (EngineGateway gateway = EngineGateway.create()) {
            int threads = 4;
            int each = 20;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            try {
                for (int t = 0; t < threads; t++) {
                    int id = t;
                    futures.add(pool.submit(() -> {
                        start.await();
                        for (int i = 0; i < each; i++) {
                            gateway.submit(limit(Side.BUY, "100.00", 1, "t" + id + "-" + i));
                        }
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> future : futures) {
                    future.get(10, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            ReplicationStatus status = gateway.replicationStatus();
            assertEquals(threads * (long) each, status.confirmedIndex());
            assertEquals(status.confirmedIndex(), gateway.journalSnapshot().appended());
            assertEquals(0L, status.lag());
            assertEquals(0L, status.rejected());
            assertEquals(0L, status.abandoned());
            assertTrue(status.inStep());
            assertTrue(status.prefixMatches());
            assertTrue(status.chainsEqual());
            assertTrue(gateway.replayJournal().agrees(), gateway.replayJournal().mismatches().toString());
        }
    }

    private static NewOrder limit(Side side, String price, long quantity, String clientOrderId) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, 2),
                quantity,
                clientOrderId,
                "DESK"
        );
    }
}
