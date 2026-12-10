package exchange.journal;

import exchange.domain.ExecType;
import exchange.domain.ExecutionReport;
import exchange.domain.NewOrder;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.RejectReason;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchResult;
import exchange.engine.MatchingException;
import exchange.ingress.IngressEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JournalTest {
    @Test
    void anEmptyJournalHasAGenesisChain() {
        Journal journal = new Journal(4);
        Journal.Snapshot snapshot = journal.snapshot();
        assertEquals(0L, snapshot.appended());
        assertEquals(0, snapshot.retained());
        assertEquals(0L, snapshot.dropped());
        assertEquals(0, snapshot.pending());
        assertEquals(JournalChain.GENESIS, snapshot.chain());
        assertEquals("00000000", JournalChain.hex(snapshot.chain()));
        assertTrue(snapshot.entries().isEmpty());
    }

    @Test
    void theLineIsVisibleBeforeTheOutcomeIsSealed() {
        Journal journal = new Journal();
        IngressEvent event = enter(4L, order("maker"));
        journal.append(event, 4L);

        Journal.Snapshot open = journal.snapshot();
        assertEquals(1L, open.appended());
        assertEquals(1, open.pending());
        JournalRecord record = open.entries().get(0);
        assertTrue(record.open());
        assertEquals(1L, record.index());
        assertEquals(4L, record.ringSequence());
        assertEquals(JournalChain.GENESIS, record.previousChain());
        assertEquals(JournalChain.link(JournalChain.GENESIS, record.line()), record.chain());
        assertEquals(order("maker"), JournalCodec.decode(record.line()).order());
        assertEquals("ENTER 7:BTC-USD SELL LIMIT GTC 10000 3 5:maker 4:DESK", record.line());

        int chainBeforeSeal = open.chain();
        journal.seal(JournalOutcome.applied(7L, "NEW", 1L, List.of(), null, "BTC-USD"));
        JournalRecord sealed = journal.snapshot().entries().get(0);
        assertFalse(sealed.open());
        assertEquals(chainBeforeSeal, sealed.chain());
        assertEquals(record.line(), sealed.line());
        assertEquals(7L, sealed.outcome().orderId());
        assertTrue(open.entries().get(0).open());
        assertEquals(0, journal.snapshot().pending());
    }

    @Test
    void aSecondAppendWaitsUntilTheOpenRecordIsSealed() {
        Journal journal = new Journal();
        journal.append(enter(0L, order("one")), 0L);
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> journal.append(enter(1L, order("two")), 1L));
        assertEquals("journal record 1 is still open", error.getMessage());
        assertEquals(1L, journal.snapshot().appended());
    }

    @Test
    void readsAreNotCommands() {
        Journal journal = new Journal();
        for (IngressEvent.Kind kind : List.of(IngressEvent.Kind.APPLY, IngressEvent.Kind.SKIP, IngressEvent.Kind.NONE)) {
            IngressEvent event = new IngressEvent();
            event.prepare(1L);
            switch (kind) {
                case APPLY -> event.apply(engine -> null);
                case SKIP -> event.skip();
                case NONE -> {
                }
                default -> throw new AssertionError(kind);
            }
            journal.append(event, 1L);
        }
        assertEquals(0L, journal.snapshot().appended());
        assertThrows(IllegalStateException.class, () -> journal.seal(JournalOutcome.failed("ERROR", "none")));
    }

    @Test
    void sealingFromTheSlotCopiesTheMatch() {
        Journal journal = new Journal();
        IngressEvent event = enter(2L, order("taker"));
        journal.append(event, 2L);
        Order filled = new Order(
                2, "taker", "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                10_000L, 1, 1, OrderStatus.FILLED, null, 3L, "TAKER"
        );
        event.storeMatch(new MatchResult(
                filled,
                List.of(new exchange.domain.Trade(8L, "BTC-USD", 10_000L, 1, 2L, 1L, Side.BUY, 4L)),
                List.of(
                        ExecutionReport.of(filled, ExecType.NEW, 0, null, null, null, 3L),
                        ExecutionReport.of(filled, ExecType.TRADE, 1, 10_000L, 8L, null, 4L)
                )
        ));
        journal.sealIfOpen(event);
        JournalOutcome outcome = journal.snapshot().entries().get(0).outcome();
        assertTrue(outcome.applied());
        assertEquals(2L, outcome.orderId());
        assertEquals("FILLED", outcome.status());
        assertEquals(4L, outcome.engineSequence());
        assertEquals(List.of(8L), outcome.tradeIds());
        assertEquals("BTC-USD", outcome.symbol());
        assertNull(outcome.fault());
    }

    @Test
    void aMatchingExceptionIsSealedAsAFaultAndDoesNotInventAnOrder() {
        Journal journal = new Journal();
        IngressEvent event = enter(1L, order("same"));
        journal.append(event, 1L);
        event.storeFailure(new MatchingException(
                MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID,
                "client order id same is already in use for BTC-USD"
        ));
        journal.sealIfOpen(event);
        JournalOutcome outcome = journal.snapshot().entries().get(0).outcome();
        assertFalse(outcome.applied());
        assertEquals(0L, outcome.orderId());
        assertEquals("DUPLICATE_CLIENT_ORDER_ID", outcome.fault());
        assertEquals("client order id same is already in use for BTC-USD", outcome.faultMessage());
    }

    @Test
    void aFailureWinsWhenTheSlotAlsoHoldsAMatch() {
        Journal journal = new Journal();
        IngressEvent event = cancel(3L, 9L);
        journal.append(event, 3L);
        Order cancelled = new Order(
                9, null, "ETH-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC,
                100L, 1, 0, OrderStatus.CANCELLED, null, 2L, "DESK"
        );
        event.storeMatch(new MatchResult(cancelled, List.of(), List.of()));
        event.storeFailure(new IllegalArgumentException("order id must be positive"));
        journal.sealIfOpen(event);
        JournalOutcome outcome = journal.snapshot().entries().get(0).outcome();
        assertEquals("IllegalArgumentException", outcome.fault());
        assertEquals("order id must be positive", outcome.faultMessage());
        assertEquals("CANCEL 9", journal.snapshot().entries().get(0).line());
    }

    @Test
    void anAbsentResultIsAnErrorFault() {
        IngressEvent event = enter(1L, order("bare"));
        assertEquals("ERROR", JournalOutcome.from(event).fault());
        assertEquals("command produced no result", JournalOutcome.from(event).faultMessage());
    }

    @Test
    void aRejectKeepsItsReason() {
        Order rejected = new Order(
                4, "fok", "XAU-USD", Side.BUY, OrderType.LIMIT, TimeInForce.FOK,
                26_500L, 1, 0, OrderStatus.REJECTED, RejectReason.FOK_NOT_FILLABLE, 6L, "TAKER"
        );
        IngressEvent event = enter(1L, order("fok"));
        event.storeMatch(new MatchResult(
                rejected,
                List.of(),
                List.of(ExecutionReport.of(rejected, ExecType.REJECTED, 0, null, null, "no", 6L))
        ));
        JournalOutcome outcome = JournalOutcome.from(event);
        assertEquals("REJECTED", outcome.status());
        assertEquals("FOK_NOT_FILLABLE", outcome.rejectReason());
        assertEquals("XAU-USD", outcome.symbol());
        assertTrue(outcome.tradeIds().isEmpty());
    }

    @Test
    void theWindowDropsTheOldestLineAndKeepsTheChain() {
        Journal journal = new Journal(2);
        journal.append(enter(10L, order("a")), 10L);
        int firstChain = journal.snapshot().chain();
        journal.seal(applied(1));
        journal.append(enter(11L, order("b")), 11L);
        journal.seal(applied(2));
        journal.append(cancel(12L, 1L), 12L);
        journal.seal(JournalOutcome.failed("UNKNOWN_ORDER", "missing"));

        Journal.Snapshot snapshot = journal.snapshot();
        assertEquals(3L, snapshot.appended());
        assertEquals(2, snapshot.retained());
        assertEquals(1L, snapshot.dropped());
        assertEquals(0, snapshot.pending());
        assertEquals(2L, snapshot.entries().get(0).index());
        assertEquals(3L, snapshot.entries().get(1).index());
        assertEquals(firstChain, snapshot.entries().get(0).previousChain());
        assertEquals(
                JournalChain.link(snapshot.entries().get(0).chain(), snapshot.entries().get(1).line()),
                snapshot.chain()
        );
        assertEquals("CANCEL 1", snapshot.entries().get(1).line());
    }

    @Test
    void sealingTwiceIsANoOpTheSecondTimeAndASealedRecordStaysSealed() {
        Journal journal = new Journal();
        IngressEvent event = enter(0L, order("once"));
        journal.append(event, 0L);
        journal.seal(applied(1));
        journal.sealIfOpen(event);
        assertEquals(1L, journal.snapshot().appended());
        JournalRecord record = journal.snapshot().entries().get(0);
        assertThrows(IllegalStateException.class, () -> record.seal(applied(2)));
        JournalRecord replaced = record.withOutcome(applied(2));
        assertEquals(1L, record.outcome().orderId());
        assertEquals(2L, replaced.outcome().orderId());
        assertEquals(record.line(), replaced.line());
    }

    @Test
    void capacityAndRingSequenceAreChecked() {
        assertThrows(IllegalArgumentException.class, () -> new Journal(0));
        assertThrows(IllegalArgumentException.class, () -> new Journal(1_048_577));
        Journal journal = new Journal(1);
        assertThrows(IllegalArgumentException.class, () -> journal.append(enter(0L, order("x")), -1L));
        assertEquals(0L, journal.snapshot().appended());
    }

    @Test
    void abandoningAnOpenRecordRewindsTheChain() {
        Journal journal = new Journal();
        assertThrows(IllegalStateException.class, journal::abandon);

        journal.append(enter(0L, order("one")), 0L);
        Journal.Snapshot open = journal.snapshot();
        journal.abandon();
        assertEquals(0L, journal.snapshot().appended());
        assertEquals(0, journal.snapshot().pending());
        assertEquals(JournalChain.GENESIS, journal.snapshot().chain());
        assertTrue(journal.snapshot().entries().isEmpty());
        assertEquals(1L, open.appended());
        assertTrue(open.entries().get(0).open());

        journal.append(enter(1L, order("two")), 1L);
        assertEquals(1L, journal.openRecord().index());
        journal.seal(applied(1));
        int firstChain = journal.snapshot().chain();
        journal.append(cancel(2L, 1L), 2L);
        assertEquals(2L, journal.openRecord().index());
        journal.abandon();
        assertEquals(1L, journal.snapshot().appended());
        assertEquals(0, journal.snapshot().pending());
        assertEquals(firstChain, journal.snapshot().chain());
        assertEquals(1, journal.snapshot().entries().size());
        assertEquals(1L, journal.snapshot().entries().get(0).index());
        assertThrows(IllegalStateException.class, journal::abandon);

        journal.append(cancel(3L, 1L), 3L);
        assertEquals(2L, journal.openRecord().index());
        assertEquals(firstChain, journal.openRecord().previousChain());
        assertTrue(journal.openRecord().line().startsWith("CANCEL "));
    }

    @Test
    void anOpenCancelCannotBeSealedByARead() {
        Journal journal = new Journal();
        journal.append(cancel(1L, 4L), 1L);
        IngressEvent read = new IngressEvent();
        read.prepare(1L);
        read.apply(engine -> null);
        assertThrows(IllegalStateException.class, () -> journal.sealIfOpen(read));
        assertEquals(1, journal.snapshot().pending());
    }

    private static JournalOutcome applied(long orderId) {
        return JournalOutcome.applied(orderId, "NEW", orderId, List.of(), null, "BTC-USD");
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

    private static NewOrder order(String clientOrderId) {
        return new NewOrder(
                "BTC-USD",
                clientOrderId.equals("taker") || clientOrderId.equals("fok") || clientOrderId.equals("bare")
                        ? Side.BUY
                        : Side.SELL,
                OrderType.LIMIT,
                TimeInForce.GTC,
                10_000L,
                clientOrderId.equals("maker") ? 3 : 1,
                clientOrderId,
                clientOrderId.equals("taker") ? "TAKER" : "DESK"
        );
    }
}
