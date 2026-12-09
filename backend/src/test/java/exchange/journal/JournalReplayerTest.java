package exchange.journal;

import exchange.domain.AccountRegistry;
import exchange.domain.InstrumentRegistry;
import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import exchange.ingress.IngressEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JournalReplayerTest {
    @Test
    void anEmptyLogAgrees() {
        ReplayReport report = replay(Journal.Snapshot.empty(8));
        assertTrue(report.agrees());
        assertEquals(0, report.compared());
        assertTrue(report.chainValid());
        assertTrue(report.complete());
    }

    @Test
    void theLineIsStoredBeforeTheBookChangesAndReplayRepeatsTheTradeIds() {
        MatchingEngine direct = MatchingEngine.withDefaults();
        MatchingEngine live = MatchingEngine.withDefaults();
        Journal journal = new Journal();
        JournalStage stage = new JournalStage(journal);
        List<NewOrder> orders = List.of(
                limit(Side.SELL, "100.00", 2, "a"),
                limit(Side.SELL, "101.00", 1, "b"),
                limit(Side.BUY, "101.00", 3, "c")
        );
        long sequence = 0;
        for (NewOrder order : orders) {
            MatchResult expected = direct.submit(order);
            IngressEvent event = enter(sequence, order);
            stage.onEvent(event, sequence);
            JournalRecord open = journal.snapshot().entries().get(journal.snapshot().entries().size() - 1);
            assertTrue(open.open());
            assertEquals(order, JournalCodec.decode(open.line()).order());
            event.storeMatch(live.submit(order));
            stage.afterEvent(event, sequence);
            assertEquals(expected.trades().stream().map(trade -> trade.tradeId()).toList(),
                    journal.snapshot().entries().get(journal.snapshot().entries().size() - 1).outcome().tradeIds());
            sequence++;
        }
        assertEquals(List.of(1L, 2L), journal.snapshot().entries().get(2).outcome().tradeIds());
        ReplayReport report = replay(journal.snapshot());
        assertTrue(report.agrees(), report.mismatches().toString());
        assertEquals(3, report.matched());
    }

    @Test
    void faultsAndRejectsReplayToTheSameCodes() {
        MatchingEngine live = MatchingEngine.withDefaults();
        Journal journal = new Journal();
        JournalStage stage = new JournalStage(journal);
        apply(stage, live, enter(0, limit(Side.BUY, "100.00", 1, "once")), 0);
        IngressEvent duplicate = enter(1, limit(Side.BUY, "100.00", 1, "once"));
        stage.onEvent(duplicate, 1);
        MatchingException error = assertThrows(MatchingException.class, () -> live.submit(duplicate.order()));
        assertEquals(MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID, error.code());
        duplicate.storeFailure(error);
        stage.afterEvent(duplicate, 1);
        apply(stage, live, enter(2, limit(Side.BUY, "90.00", 5, "fok", TimeInForce.FOK)), 2);
        IngressEvent missing = cancel(3, 40);
        stage.onEvent(missing, 3);
        MatchingException unknown = assertThrows(MatchingException.class, () -> live.cancel(40));
        missing.storeFailure(unknown);
        stage.afterEvent(missing, 3);

        ReplayReport report = replay(journal.snapshot());
        assertTrue(report.agrees(), report.mismatches().toString());
        assertEquals("DUPLICATE_CLIENT_ORDER_ID", journal.snapshot().entries().get(1).outcome().fault());
        assertEquals("REJECTED", journal.snapshot().entries().get(2).outcome().status());
        assertEquals("FOK_NOT_FILLABLE", journal.snapshot().entries().get(2).outcome().rejectReason());
        assertEquals("UNKNOWN_ORDER", journal.snapshot().entries().get(3).outcome().fault());
    }

    @Test
    void aTamperedOrderIdFailsTheReplayAndLeavesTheChainIntact() {
        Journal.Snapshot snapshot = traded();
        JournalRecord original = snapshot.entries().get(2);
        JournalRecord forged = original.withOutcome(JournalOutcome.applied(
                original.outcome().orderId() + 9,
                original.outcome().status(),
                original.outcome().engineSequence(),
                original.outcome().tradeIds(),
                original.outcome().rejectReason(),
                original.outcome().symbol()
        ));
        ReplayReport report = replay(replace(snapshot, 2, forged));
        assertTrue(report.chainValid());
        assertTrue(report.complete());
        assertFalse(report.agrees());
        assertEquals("ORDER_ID", report.mismatches().get(0).field());
        assertEquals("12", report.mismatches().get(0).expected());
        assertEquals("3", report.mismatches().get(0).actual());
        assertEquals(3, report.compared());
        assertEquals(2, report.matched());
    }

    @Test
    void aRewrittenLineBreaksTheChainBeforeTheEngineRuns() {
        Journal.Snapshot snapshot = traded();
        JournalRecord original = snapshot.entries().get(0);
        JournalRecord rewritten = new JournalRecord(
                original.index(),
                original.ringSequence(),
                original.previousChain(),
                original.chain(),
                original.line() + " ",
                original.kind(),
                original.order(),
                original.cancelOrderId(),
                original.outcome()
        );
        ReplayReport report = replay(replace(snapshot, 0, rewritten));
        assertFalse(report.chainValid());
        assertFalse(report.complete());
        assertEquals(0, report.compared());
        assertEquals("CHAIN", report.mismatches().get(0).field());
    }

    @Test
    void aDroppedWindowIsCheckedAndNotReplayed() {
        Journal journal = new Journal(1);
        JournalStage stage = new JournalStage(journal);
        MatchingEngine live = MatchingEngine.withDefaults();
        apply(stage, live, enter(0, limit(Side.BUY, "100.00", 1, "a")), 0);
        apply(stage, live, enter(1, limit(Side.BUY, "99.00", 1, "b")), 1);
        ReplayReport report = replay(journal.snapshot());
        assertTrue(report.chainValid());
        assertFalse(report.complete());
        assertEquals(1L, report.dropped());
        assertEquals(0, report.compared());
        assertFalse(report.agrees());
    }

    @Test
    void anOpenRecordWaits() {
        Journal journal = new Journal();
        journal.append(enter(0, limit(Side.BUY, "100.00", 1, "open")), 0);
        ReplayReport report = replay(journal.snapshot());
        assertTrue(report.chainValid());
        assertFalse(report.complete());
        assertEquals(1, report.pending());
        assertEquals(0, report.compared());
    }

    @Test
    void aLineThatDoesNotDecodeIsAMismatch() {
        NewOrder order = limit(Side.BUY, "100.00", 1, "bad");
        String line = "ENTER not-a-line";
        int chain = JournalChain.link(JournalChain.GENESIS, line);
        JournalRecord record = new JournalRecord(
                1, 0, JournalChain.GENESIS, chain, line, JournalKind.ENTER, order, 0,
                JournalOutcome.applied(1, "NEW", 1, List.of(), null, "BTC-USD")
        );
        Journal.Snapshot snapshot = new Journal.Snapshot(8, 1, 1, 0, 0, chain, List.of(record));
        ReplayReport report = replay(snapshot);
        assertTrue(report.chainValid());
        assertTrue(report.complete());
        assertEquals("LINE", report.mismatches().get(0).field());
        assertEquals(1, report.compared());
        assertEquals(0, report.matched());
    }

    @Test
    void anIndexGapIsNotAFullPrefix() {
        Journal.Snapshot snapshot = traded();
        JournalRecord third = snapshot.entries().get(2);
        JournalRecord skipped = new JournalRecord(
                4,
                third.ringSequence(),
                third.previousChain(),
                third.chain(),
                third.line(),
                third.kind(),
                third.order(),
                third.cancelOrderId(),
                third.outcome()
        );
        List<JournalRecord> entries = List.of(snapshot.entries().get(0), snapshot.entries().get(1), skipped);
        Journal.Snapshot gapped = new Journal.Snapshot(
                snapshot.capacity(),
                4,
                3,
                1,
                0,
                snapshot.chain(),
                entries
        );
        ReplayReport report = replay(gapped);
        assertFalse(report.complete());
        assertEquals(0, report.compared());
        assertEquals("INDEX", report.mismatches().get(0).field());
    }

    private static ReplayReport replay(Journal.Snapshot snapshot) {
        return JournalReplayer.replay(snapshot, InstrumentRegistry.defaults(), AccountRegistry.defaults());
    }

    private static Journal.Snapshot traded() {
        MatchingEngine live = MatchingEngine.withDefaults();
        Journal journal = new Journal();
        JournalStage stage = new JournalStage(journal);
        apply(stage, live, enter(0, limit(Side.SELL, "100.00", 2, "a")), 0);
        apply(stage, live, enter(1, limit(Side.SELL, "101.00", 1, "b")), 1);
        apply(stage, live, enter(2, limit(Side.BUY, "101.00", 3, "c")), 2);
        return journal.snapshot();
    }

    private static Journal.Snapshot replace(Journal.Snapshot snapshot, int index, JournalRecord record) {
        List<JournalRecord> entries = new ArrayList<>(snapshot.entries());
        entries.set(index, record);
        return new Journal.Snapshot(
                snapshot.capacity(),
                snapshot.appended(),
                snapshot.retained(),
                snapshot.dropped(),
                snapshot.pending(),
                snapshot.chain(),
                entries
        );
    }

    private static void apply(JournalStage stage, MatchingEngine live, IngressEvent event, long sequence) {
        stage.onEvent(event, sequence);
        try {
            if (event.kind() == IngressEvent.Kind.ENTER) {
                event.storeMatch(live.submit(event.order()));
            } else {
                event.storeMatch(live.cancel(event.orderId()));
            }
        } catch (RuntimeException ex) {
            event.storeFailure(ex);
        }
        stage.afterEvent(event, sequence);
    }

    private static IngressEvent enter(long sequence, NewOrder order) {
        IngressEvent event = new IngressEvent();
        event.prepare(sequence);
        event.enter(order);
        return event;
    }

    private static IngressEvent cancel(long sequence, long orderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(sequence);
        event.cancel(orderId);
        return event;
    }

    private static NewOrder limit(Side side, String price, long quantity, String clientOrderId) {
        return limit(side, price, quantity, clientOrderId, TimeInForce.GTC);
    }

    private static NewOrder limit(Side side, String price, long quantity, String clientOrderId, TimeInForce timeInForce) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                timeInForce,
                Price.parse(price, 2),
                quantity,
                clientOrderId,
                "DESK"
        );
    }

}
