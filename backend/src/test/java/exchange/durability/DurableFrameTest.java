package exchange.durability;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalCodec;
import exchange.journal.JournalKind;
import exchange.journal.JournalOutcome;
import exchange.journal.JournalRecord;
import exchange.ingress.IngressEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DurableFrameTest {
    @Test
    void anAppliedEnterRoundTripsAndTheCommandLineIsUnchanged() {
        JournalRecord record = sealed(enter("desk bid", "DESK", Side.BUY, 6_500_000L, 2), applied(1L, "NEW", 1L, List.of(), null));
        String frame = DurableFrame.encode(record);

        assertTrue(frame.startsWith("J1 1 4 "));
        assertTrue(frame.contains(record.line()));
        assertEquals(record.line(), JournalCodec.encodeEnter(record.order()));

        JournalRecord decoded = DurableFrame.decode(frame);
        assertEquals(record, decoded);
        assertEquals(record.line(), decoded.line());
        assertEquals(JournalChain.link(record.previousChain(), record.line()), decoded.chain());
        assertFalse(decoded.open());
        assertEquals(1L, decoded.outcome().orderId());
        assertEquals("NEW", decoded.outcome().status());
    }

    @Test
    void aFillKeepsItsTradeIdsAndARejectReason() {
        JournalRecord record = sealed(
                enter("taker", "TAKER", Side.BUY, 6_500_000L, 2),
                JournalOutcome.applied(2L, "FILLED", 3L, List.of(1L, 2L), "NO_LIQUIDITY", "BTC-USD")
        );
        JournalRecord decoded = DurableFrame.decode(DurableFrame.encode(record));
        assertEquals(List.of(1L, 2L), decoded.outcome().tradeIds());
        assertEquals("NO_LIQUIDITY", decoded.outcome().rejectReason());
        assertEquals("FILLED", decoded.outcome().status());
        assertEquals(3L, decoded.outcome().engineSequence());
        assertEquals("BTC-USD", decoded.outcome().symbol());
    }

    @Test
    void aFaultKeepsAMessageThatContainsSpaces() {
        Journal journal = new Journal();
        journal.append(cancel(9L), 9L);
        journal.seal(JournalOutcome.failed("UNKNOWN_ORDER", "order 9 is not working"));
        JournalRecord record = journal.snapshot().entries().get(0);

        JournalRecord decoded = DurableFrame.decode(DurableFrame.encode(record));
        assertEquals(record, decoded);
        assertEquals(JournalKind.CANCEL, decoded.kind());
        assertEquals(9L, decoded.cancelOrderId());
        assertFalse(decoded.outcome().applied());
        assertEquals("UNKNOWN_ORDER", decoded.outcome().fault());
        assertEquals("order 9 is not working", decoded.outcome().faultMessage());
    }

    @Test
    void aClientOrderIdWithASpaceStaysInsideTheCommand() {
        NewOrder order = new NewOrder(
                "BTC-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 1, "desk bid", "DESK"
        );
        String line = JournalCodec.encodeEnter(order);
        assertTrue(line.contains("8:desk bid"));
        JournalRecord record = new JournalRecord(
                3L,
                11L,
                JournalChain.GENESIS,
                JournalChain.link(JournalChain.GENESIS, line),
                line,
                JournalKind.ENTER,
                order,
                0L,
                applied(4L, "NEW", 2L, List.of(), null)
        );
        JournalRecord decoded = DurableFrame.decode(DurableFrame.encode(record));
        assertEquals("desk bid", decoded.order().clientOrderId());
        assertEquals(line, decoded.line());
        assertEquals(3L, decoded.index());
        assertEquals(11L, decoded.ringSequence());
    }

    @Test
    void aMarketOrderKeepsTheMissingPrice() {
        NewOrder order = new NewOrder(
                "ETH-USD", Side.BUY, OrderType.MARKET, TimeInForce.IOC, null, 5, null, "TAKER"
        );
        String line = JournalCodec.encodeEnter(order);
        JournalRecord record = new JournalRecord(
                1L,
                0L,
                JournalChain.GENESIS,
                JournalChain.link(JournalChain.GENESIS, line),
                line,
                JournalKind.ENTER,
                order,
                0L,
                applied(1L, "EXPIRED", 1L, List.of(), null)
        );
        JournalRecord decoded = DurableFrame.decode(DurableFrame.encode(record));
        assertEquals(order, decoded.order());
        assertEquals(null, decoded.order().priceTicks());
        assertEquals("EXPIRED", decoded.outcome().status());
    }

    @Test
    void anOpenRecordIsNotAFrame() {
        Journal journal = new Journal();
        journal.append(enter("open", "DESK", Side.SELL, 100L, 1), 1L);
        JournalRecord open = journal.openRecord();
        DurableException error = assertThrows(DurableException.class, () -> DurableFrame.encode(open));
        assertEquals("an open record is not durable", error.getMessage());
    }

    @Test
    void aChecksumThatDoesNotMatchTheLineIsRejected() {
        JournalRecord record = sealed(enter("desk", "DESK", Side.SELL, 100L, 1), applied(1L, "NEW", 1L, List.of(), null));
        String frame = DurableFrame.encode(record);
        String broken = frame.replace(JournalChain.hex(record.chain()), "00000000");
        if (JournalChain.hex(record.chain()).equals("00000000")) {
            broken = frame.replace(JournalChain.hex(record.previousChain()), "00000001");
        }
        String candidate = broken;
        DurableException error = assertThrows(DurableException.class, () -> DurableFrame.decode(candidate));
        assertTrue(error.getMessage().startsWith("checksum "));
    }

    @Test
    void aRewrittenCommandIsRejectedEvenWhenTheFrameChecksumWasNotUpdated() {
        JournalRecord record = sealed(enter("desk", "DESK", Side.SELL, 100L, 1), applied(1L, "NEW", 1L, List.of(), null));
        String frame = DurableFrame.encode(record);
        String rewritten = frame.replace("SELL", "BUY!");
        assertThrows(DurableException.class, () -> DurableFrame.decode(rewritten));
    }

    @Test
    void numbersMustBeCanonicalAndTheKindMustBeKnown() {
        JournalRecord record = sealed(enter("desk", "DESK", Side.SELL, 100L, 1), applied(1L, "NEW", 1L, List.of(), null));
        String frame = DurableFrame.encode(record);
        assertThrows(DurableException.class, () -> DurableFrame.decode(frame.replace("J1 1 ", "J1 01 ")));
        assertThrows(DurableException.class, () -> DurableFrame.decode(frame.replace("J1 ", "J2 ")));
        assertThrows(DurableException.class, () -> DurableFrame.decode(""));
        assertThrows(DurableException.class, () -> DurableFrame.encode(null));
        assertThrows(DurableException.class, () -> DurableFrame.decode(frame + " trailing"));
    }

    @Test
    void aSecondLineLinksToTheFirst() {
        Journal journal = new Journal();
        journal.append(enter("one", "DESK", Side.SELL, 100L, 1), 0L);
        journal.seal(applied(1L, "NEW", 1L, List.of(), null));
        journal.append(enter("two", "TAKER", Side.BUY, 100L, 1), 1L);
        journal.seal(applied(2L, "FILLED", 2L, List.of(1L), null));
        JournalRecord first = journal.snapshot().entries().get(0);
        JournalRecord second = journal.snapshot().entries().get(1);

        JournalRecord decoded = DurableFrame.decode(DurableFrame.encode(second));
        assertEquals(first.chain(), decoded.previousChain());
        assertEquals(second.chain(), decoded.chain());
        assertEquals(2L, decoded.index());
        assertEquals(List.of(1L), decoded.outcome().tradeIds());
    }

    @Test
    void anEmptyFaultMessageAndAHighChainBitRoundTrip() {
        String line = JournalCodec.encodeCancel(4L);
        int previous = 0x8000_0000;
        JournalRecord record = new JournalRecord(
                8L,
                3L,
                previous,
                JournalChain.link(previous, line),
                line,
                JournalKind.CANCEL,
                null,
                4L,
                JournalOutcome.failed("ERROR", "")
        );
        String frame = DurableFrame.encode(record);
        assertTrue(frame.contains(" " + JournalChain.hex(previous) + " "));
        JournalRecord decoded = DurableFrame.decode(frame);
        assertEquals(record, decoded);
        assertEquals("", decoded.outcome().faultMessage());
        assertEquals(previous, decoded.previousChain());
    }

    private static JournalRecord sealed(IngressEvent event, JournalOutcome outcome) {
        Journal journal = new Journal();
        journal.append(event, 4L);
        journal.seal(outcome);
        return journal.snapshot().entries().get(0);
    }

    private static JournalOutcome applied(long orderId, String status, long sequence, List<Long> trades, String reject) {
        return JournalOutcome.applied(orderId, status, sequence, trades, reject, "BTC-USD");
    }

    private static IngressEvent enter(String clientOrderId, String account, Side side, long price, long quantity) {
        IngressEvent event = new IngressEvent();
        event.prepare(4L);
        event.enter(new NewOrder(
                "BTC-USD", side, OrderType.LIMIT, TimeInForce.GTC, price, quantity, clientOrderId, account
        ));
        return event;
    }

    private static IngressEvent cancel(long orderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(9L);
        event.cancel(orderId);
        return event;
    }
}
