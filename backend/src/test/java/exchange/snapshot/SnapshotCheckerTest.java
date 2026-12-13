package exchange.snapshot;

import exchange.domain.AccountRegistry;
import exchange.domain.InstrumentRegistry;
import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.EngineGateway;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import exchange.ingress.IngressEvent;
import exchange.journal.Journal;
import exchange.journal.JournalOutcome;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotCheckerTest {
    @Test
    void aTipSnapshotAgreesAndStillAgreesAfterTheNextCommand() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.submit(order(Side.SELL, "100.50", 4, "maker", "DESK", TimeInForce.GTC));
            gateway.submit(order(Side.BUY, "100.50", 4, "taker", "TAKER", TimeInForce.GTC));
            gateway.submit(order(Side.BUY, "90.00", 1, "fok", "TAKER", TimeInForce.FOK));
            assertThrows(MatchingException.class,
                    () -> gateway.submit(order(Side.SELL, "100.00", 1, "maker", "DESK", TimeInForce.GTC)));
            assertThrows(MatchingException.class, () -> gateway.cancel(99));

            BookImage live = gateway.execute(MatchingEngine::image);
            ExchangeSnapshot shot = new SnapshotStore().take(live, gateway.journalSnapshot());
            SnapshotReport report = check(shot, gateway.journalSnapshot(), live);
            assertTrue(report.agrees());
            assertTrue(report.anchored());
            assertTrue(report.prefixChecked());
            assertTrue(report.imageAgrees());
            assertEquals(0, report.suffixApplied());
            assertEquals(0, report.mismatches().size());
            assertEquals(gateway.journalSnapshot().appended(), report.liveAppended());

            gateway.submit(order(Side.BUY, "99.00", 2, "later", "DESK", TimeInForce.GTC));
            BookImage later = gateway.execute(MatchingEngine::image);
            SnapshotReport continued = check(shot, gateway.journalSnapshot(), later);
            assertTrue(continued.agrees());
            assertTrue(continued.prefixChecked());
            assertEquals(1, continued.suffixApplied());
            assertEquals(1, continued.suffixMatched());
            assertFalse(shot.image().equals(later));
        }
    }

    @Test
    void theOriginRecoversTheLiveBook() {
        try (EngineGateway gateway = EngineGateway.create()) {
            ExchangeSnapshot origin = new SnapshotStore().take(BookImage.empty(), gateway.journalSnapshot());
            gateway.submit(order(Side.BUY, "100.00", 3, "bid", "DESK", TimeInForce.GTC));
            gateway.submit(order(Side.SELL, "100.00", 1, "hit", "TAKER", TimeInForce.GTC));
            BookImage live = gateway.execute(MatchingEngine::image);
            SnapshotReport report = check(origin, gateway.journalSnapshot(), live);
            assertTrue(report.agrees());
            assertTrue(report.prefixChecked());
            assertEquals(2, report.suffixApplied());
            assertEquals(2, report.suffixMatched());
            assertEquals(0L, report.journalIndex());
        }
    }

    @Test
    void aWrongChainAndAnEmptyImageDoNotAgree() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.submit(order(Side.BUY, "100.00", 1, "bid", "DESK", TimeInForce.GTC));
            BookImage live = gateway.execute(MatchingEngine::image);
            ExchangeSnapshot shot = new SnapshotStore().take(live, gateway.journalSnapshot());
            ExchangeSnapshot wrongChain = new ExchangeSnapshot(
                    shot.id(), shot.journalIndex(), shot.journalChain() ^ 0xff, shot.image());
            SnapshotReport chain = check(wrongChain, gateway.journalSnapshot(), live);
            assertFalse(chain.anchored());
            assertFalse(chain.recoverable());
            assertFalse(chain.agrees());
            assertEquals("CHAIN", chain.mismatches().get(0).field());

            ExchangeSnapshot empty = new ExchangeSnapshot(9, shot.journalIndex(), shot.journalChain(), BookImage.empty());
            SnapshotReport blank = check(empty, gateway.journalSnapshot(), live);
            assertTrue(blank.anchored());
            assertTrue(blank.recoverable());
            assertFalse(blank.imageAgrees());
            assertFalse(blank.agrees());
            assertTrue(blank.mismatches().stream().anyMatch(item -> item.field().equals("ORDER") || item.field().equals("BOOK")));
        }
    }

    @Test
    void aDroppedPrefixRecoversFromTheBoundaryAndNotFromBeforeIt() {
        Tape tape = new Tape(2);
        tape.enter(order(Side.SELL, "100.00", 4, "maker", "DESK", TimeInForce.GTC));
        ExchangeSnapshot early = tape.snap(1);
        tape.enter(order(Side.BUY, "100.00", 4, "taker", "TAKER", TimeInForce.GTC));
        ExchangeSnapshot boundary = tape.snap(2);
        tape.enter(order(Side.SELL, "100.00", 1, "maker", "DESK", TimeInForce.GTC));
        tape.enter(order(Side.BUY, "99.00", 2, "bid", "DESK", TimeInForce.GTC));

        assertEquals(2L, tape.journal.snapshot().dropped());
        BookImage live = tape.engine.image();
        SnapshotReport gap = check(early, tape.journal.snapshot(), live);
        assertFalse(gap.anchored());
        assertFalse(gap.recoverable());
        assertFalse(gap.agrees());
        assertEquals("GAP", gap.mismatches().get(0).field());

        SnapshotReport recovered = check(boundary, tape.journal.snapshot(), live);
        assertTrue(recovered.agrees());
        assertFalse(recovered.prefixChecked());
        assertEquals(2, recovered.suffixApplied());
        assertEquals(2, recovered.suffixMatched());
        assertEquals(2L, recovered.journalIndex());
        assertEquals(4L, recovered.liveAppended());
    }

    private static SnapshotReport check(ExchangeSnapshot shot, exchange.journal.Journal.Snapshot journal, BookImage live) {
        return SnapshotChecker.check(shot, journal, live, InstrumentRegistry.defaults(), AccountRegistry.defaults());
    }

    private static NewOrder order(
            Side side,
            String price,
            long quantity,
            String client,
            String account,
            TimeInForce timeInForce
    ) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                timeInForce,
                exchange.domain.Price.parse(price, 2),
                quantity,
                client,
                account
        );
    }

    private static final class Tape {
        final MatchingEngine engine = MatchingEngine.withDefaults();
        final Journal journal;
        long ring;

        Tape(int capacity) {
            this.journal = new Journal(capacity);
        }

        void enter(NewOrder order) {
            IngressEvent event = new IngressEvent();
            event.prepare(ring);
            event.enter(order);
            journal.append(event, ring);
            try {
                event.storeMatch(engine.submit(order));
            } catch (RuntimeException ex) {
                event.storeFailure(ex);
            }
            journal.seal(JournalOutcome.from(event));
            ring++;
        }

        ExchangeSnapshot snap(long id) {
            exchange.journal.Journal.Snapshot journal = this.journal.snapshot();
            return new ExchangeSnapshot(id, journal.appended(), journal.chain(), engine.image());
        }
    }
}
