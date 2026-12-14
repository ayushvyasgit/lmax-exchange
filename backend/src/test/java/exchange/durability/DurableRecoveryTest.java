package exchange.durability;

import exchange.domain.AccountRegistry;
import exchange.domain.InstrumentRegistry;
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
import exchange.journal.Journal;
import exchange.journal.JournalOutcome;
import exchange.snapshot.BookImage;
import exchange.snapshot.ExchangeSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DurableRecoveryTest {
    @TempDir
    Path dir;

    @Test
    void aRestartWithoutASnapshotReplaysFromTheFirstLine() throws Exception {
        BookImage live;
        long appended;
        try (EngineGateway gateway = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            gateway.submit(limit(Side.SELL, "100.00", 2, "maker"));
            gateway.submit(limit(Side.BUY, "100.00", 1, "taker"));
            live = gateway.execute(MatchingEngine::image);
            appended = gateway.journalSnapshot().appended();
            assertTrue(gateway.durability().enabled());
            assertFalse(gateway.durability().genesis());
            assertEquals(0L, gateway.durability().recoverySnapshotId());
            assertEquals(0, gateway.durability().suffixApplied());
            assertEquals(appended, gateway.durability().appended());
            String file = Files.readString(dir.resolve("journal.log"));
            assertTrue(file.contains(gateway.journalSnapshot().entries().get(0).line()));
        }

        try (EngineGateway restored = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            assertEquals(live, restored.execute(MatchingEngine::image));
            assertEquals(appended, restored.journalSnapshot().appended());
            assertTrue(restored.durability().genesis());
            assertTrue(restored.replayJournal().agrees());
            MatchResult next = restored.submit(limit(Side.BUY, "99.00", 1, "again"));
            assertEquals(live.nextOrderId(), next.order().id());
            assertEquals(appended + 1, restored.journalSnapshot().appended());
            assertTrue(restored.replicationStatus().inStep());
        }
    }

    @Test
    void aRestartUsesTheNewestSnapshotAndDoesNotReplayItsPrefix() throws Exception {
        BookImage live;
        long snapshotId;
        long snapshotIndex;
        try (EngineGateway gateway = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            gateway.submit(limit(Side.SELL, "100.50", 4, "maker"));
            gateway.submit(limit(Side.BUY, "100.50", 1, "taker"));
            ExchangeSnapshot older = gateway.takeSnapshot();
            gateway.submit(limit(Side.BUY, "99.00", 2, "bid"));
            ExchangeSnapshot newer = gateway.takeSnapshot();
            MatchResult cancelled = gateway.submit(limit(Side.SELL, "101.00", 1, "offer"));
            gateway.cancel(cancelled.order().id());
            MatchingException duplicate = assertThrows(MatchingException.class,
                    () -> gateway.submit(limit(Side.BUY, "99.00", 1, "bid")));
            assertEquals(MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID, duplicate.code());
            live = gateway.execute(MatchingEngine::image);
            snapshotId = newer.id();
            snapshotIndex = newer.journalIndex();
            assertTrue(snapshotIndex > older.journalIndex());
            assertEquals(snapshotId, gateway.durability().newestSnapshotId());
            long applied = gateway.status().applied();
            gateway.durability();
            assertEquals(applied, gateway.status().applied());
        }

        try (EngineGateway restored = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            assertEquals(live, restored.execute(MatchingEngine::image));
            assertEquals(snapshotId, restored.durability().recoverySnapshotId());
            assertEquals(snapshotIndex, restored.durability().recoveryIndex());
            assertTrue(restored.durability().suffixApplied() > 0);
            assertEquals(restored.durability().suffixApplied(), restored.durability().suffixMatched());
            assertFalse(restored.durability().genesis());
            assertEquals(snapshotId, restored.snapshot(snapshotId).orElseThrow().id());
            assertTrue(restored.checkSnapshot(snapshotId).agrees());
            MatchResult next = restored.submit(limit(Side.SELL, "102.00", 1, "later"));
            assertEquals(live.nextOrderId(), next.order().id());
            assertTrue(restored.replicationStatus().inStep());
        }
    }

    @Test
    void aDroppedPrefixRecoversFromTheSnapshotOnItsBoundary() throws Exception {
        long boundary;
        BookImage live;
        try (EngineGateway gateway = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            gateway.submit(limit(Side.SELL, "100.00", 2, "maker"));
            gateway.submit(limit(Side.BUY, "100.00", 2, "taker"));
            boundary = gateway.takeSnapshot().journalIndex();
            gateway.submit(limit(Side.BUY, "99.00", 1, "bid"));
            live = gateway.execute(MatchingEngine::image);
        }
        try (DurableLog log = DurableLog.open(dir.resolve("journal.log"))) {
            log.dropThrough(boundary);
            assertEquals(boundary, log.dropped());
        }

        try (EngineGateway restored = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            assertEquals(live, restored.execute(MatchingEngine::image));
            assertEquals(boundary, restored.durability().dropped());
            assertEquals(boundary, restored.durability().recoveryIndex());
            assertTrue(restored.journalSnapshot().dropped() > 0);
            assertFalse(restored.replayJournal().complete());
            assertTrue(restored.checkSnapshot(1).agrees());
            restored.submit(limit(Side.SELL, "101.00", 1, "after"));
            assertTrue(restored.replicationStatus().inStep());
        }
    }

    @Test
    void aPrefixDroppedPastTheSnapshotRefusesToStart() throws Exception {
        try (EngineGateway gateway = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            gateway.submit(limit(Side.SELL, "100.00", 1, "maker"));
            gateway.takeSnapshot();
            gateway.submit(limit(Side.BUY, "100.00", 1, "taker"));
            gateway.submit(limit(Side.BUY, "99.00", 1, "bid"));
        }
        try (DurableLog log = DurableLog.open(dir.resolve("journal.log"))) {
            log.dropThrough(log.sealed() - 1);
        }
        DurableException error = assertThrows(DurableException.class,
                () -> EngineGateway.open(MatchingEngine.withDefaults(), dir));
        assertEquals("dropped prefix is not covered by a snapshot", error.getMessage());
    }

    @Test
    void aTornTailIsDiscardedAndTheSealedBookRemains() throws Exception {
        BookImage live;
        try (EngineGateway gateway = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            gateway.submit(limit(Side.SELL, "100.00", 1, "maker"));
            live = gateway.execute(MatchingEngine::image);
        }
        Files.write(dir.resolve("journal.log"), "J1 torn".getBytes(StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.APPEND);

        try (EngineGateway restored = EngineGateway.open(MatchingEngine.withDefaults(), dir)) {
            assertEquals(live, restored.execute(MatchingEngine::image));
            assertEquals(7L, restored.durability().tornBytes());
            assertEquals(1L, restored.durability().appended());
        }
    }

    @Test
    void aSnapshotThatDisagreesWithThePrefixIsRefused() throws Exception {
        Path journal = dir.resolve("journal.log");
        Path shots = dir.resolve("snapshots");
        try (DurableLog log = DurableLog.open(journal)) {
            Session session = new Session(log);
            session.submit(limit(Side.SELL, "100.00", 1, "maker"));
            session.submit(limit(Side.BUY, "100.00", 1, "taker"));
            SnapshotArchive archive = SnapshotArchive.open(shots);
            archive.save(new ExchangeSnapshot(
                    1,
                    session.journal.snapshot().appended(),
                    session.journal.snapshot().chain(),
                    BookImage.empty()
            ));
            DurableException error = assertThrows(DurableException.class, () -> Recovery.load(
                    log, archive, InstrumentRegistry.defaults(), AccountRegistry.defaults()
            ));
            assertEquals("snapshot 1 does not match the prefix", error.getMessage());
        }
    }

    @Test
    void aMemoryGatewayReportsThatNothingIsDurable() {
        try (EngineGateway gateway = EngineGateway.create()) {
            DurableStatus status = gateway.durability();
            assertFalse(status.enabled());
            assertEquals(0L, status.appended());
            assertTrue(status.entries().isEmpty());
        }
    }

    private static NewOrder limit(Side side, String price, long quantity, String clientOrderId) {
        return new NewOrder(
                "BTC-USD", side, OrderType.LIMIT, TimeInForce.GTC,
                Price.parse(price, 2), quantity, clientOrderId, "DESK"
        );
    }

    /** Drives the engine and the file together, without the ring, so a test can store a bad image. */
    private static final class Session {
        private final MatchingEngine engine = MatchingEngine.withDefaults();
        private final Journal journal = new Journal();
        private final DurableLog log;
        private long sequence;

        private Session(DurableLog log) {
            this.log = log;
        }

        private void submit(NewOrder order) {
            IngressEvent event = new IngressEvent();
            event.prepare(sequence);
            event.enter(order);
            journal.append(event, sequence);
            event.storeMatch(engine.submit(order));
            journal.seal(JournalOutcome.from(event));
            log.append(journal.snapshot().entries().get(journal.snapshot().entries().size() - 1));
            sequence++;
        }
    }
}
