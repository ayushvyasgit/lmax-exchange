package exchange.journal;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JournalCodecTest {
    @Test
    void anEnterRoundTripsIncludingAClientIdThatContainsAColon() {
        NewOrder order = new NewOrder(
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                6_500_000L,
                1,
                "a:b",
                "desk"
        );
        String line = JournalCodec.encodeEnter(order);
        assertEquals("ENTER 7:BTC-USD BUY LIMIT GTC 6500000 1 3:a:b 4:DESK", line);
        JournalCodec.Command decoded = JournalCodec.decode(line);
        assertEquals(JournalKind.ENTER, decoded.kind());
        assertEquals(0L, decoded.cancelOrderId());
        assertEquals(order, decoded.order());
    }

    @Test
    void aMarketOrderOmitsThePriceTheClientIdAndTheAccount() {
        NewOrder order = new NewOrder(
                "ETH-USD",
                Side.SELL,
                OrderType.MARKET,
                TimeInForce.IOC,
                null,
                2,
                null,
                null
        );
        String line = JournalCodec.encodeEnter(order);
        assertEquals("ENTER 7:ETH-USD SELL MARKET IOC - 2 - -", line);
        assertEquals(order, JournalCodec.decode(line).order());
        assertNull(JournalCodec.decode(line).order().priceTicks());
        assertNull(JournalCodec.decode(line).order().accountId());
    }

    @Test
    void aSymbolWithASpaceStaysInsideItsLengthPrefix() {
        NewOrder order = new NewOrder(
                "BTC USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.FOK,
                10L,
                4,
                "",
                "TAKER"
        );
        String line = JournalCodec.encodeEnter(order);
        assertEquals("ENTER 7:BTC USD BUY LIMIT FOK 10 4 0: 5:TAKER", line);
        assertEquals(order, JournalCodec.decode(line).order());
        assertEquals("", JournalCodec.decode(line).order().clientOrderId());
    }

    @Test
    void aDashIsARealFieldAndNotANull() {
        NewOrder order = new NewOrder(
                "-",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                -5L,
                0,
                "-",
                "-"
        );
        String line = JournalCodec.encodeEnter(order);
        assertEquals("ENTER 1:- BUY LIMIT GTC -5 0 1:- 1:-", line);
        assertEquals(order, JournalCodec.decode(line).order());
    }

    @Test
    void aCancelUsesTheOrderIdAndNothingElse() {
        assertEquals("CANCEL 15", JournalCodec.encodeCancel(15));
        JournalCodec.Command decoded = JournalCodec.decode("CANCEL 15");
        assertEquals(JournalKind.CANCEL, decoded.kind());
        assertEquals(15L, decoded.cancelOrderId());
        assertNull(decoded.order());
    }

    @Test
    void encodingRejectsAMissingOrderANonPositiveCancelAndABrokenField() {
        assertThrows(IllegalArgumentException.class, () -> JournalCodec.encodeEnter(null));
        assertThrows(IllegalArgumentException.class, () -> JournalCodec.encodeCancel(0));
        assertThrows(IllegalArgumentException.class, () -> JournalCodec.encodeCancel(-3));
        NewOrder broken = new NewOrder(
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                1L,
                1,
                "bad\nid",
                null
        );
        assertThrows(IllegalArgumentException.class, () -> JournalCodec.encodeEnter(broken));
        String huge = "x".repeat(JournalCodec.MAX_FIELD + 1);
        NewOrder tooLong = new NewOrder(huge, Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 1L, 1, null, null);
        assertThrows(IllegalArgumentException.class, () -> JournalCodec.encodeEnter(tooLong));
    }

    @Test
    void decodingRejectsLinesThatAreNotCanonical() {
        assertFormat("line is empty", "");
        assertFormat("unknown journal kind", "APPLY 1");
        assertFormat("trailing input", "CANCEL 15 NOW");
        assertFormat("order id must be positive", "CANCEL 0");
        assertFormat("number has a leading zero", "CANCEL 01");
        assertFormat("number is not canonical", "CANCEL +4");
        assertFormat("expected a space", "CANCEL");
        assertFormat("length has a leading zero", "ENTER 07:BTC-USD BUY LIMIT GTC 1 1 - -");
        assertFormat("field is truncated", "ENTER 8:BTC");
        assertFormat("field is too long", "ENTER 4097:BTC BUY LIMIT GTC 1 1 - -");
        assertFormat("unknown Side", "ENTER 7:BTC-USD bid LIMIT GTC 1 1 - -");
        assertFormat("unknown SelfTradeMode", "ENTER 7:BTC-USD BUY LIMIT GTC 1 1 - - EXTRA");
        assertFormat("trailing input", "ENTER 7:BTC-USD BUY LIMIT GTC 1 1 - - DECREMENT EXTRA");
        assertFormat("expected a length", "ENTER -BUY LIMIT GTC 1 1 - -");
        assertFormat("number is not canonical", "ENTER 7:BTC-USD BUY LIMIT GTC --1 1 - -");
        assertFormat("number has a leading zero", "ENTER 7:BTC-USD BUY LIMIT GTC 01 1 - -");
    }

    @Test
    void anOlderEnterLineAllowsTheTradeAndANamedModeIsKept() {
        String older = "ENTER 7:BTC-USD BUY LIMIT GTC 6500000 1 3:a:b 4:DESK";
        NewOrder allowed = JournalCodec.decode(older).order();
        assertEquals(SelfTradeMode.ALLOW, allowed.prevention());
        assertEquals(older, JournalCodec.encodeEnter(allowed));

        NewOrder decrement = new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 6_500_000L, 1, "a:b", "DESK", SelfTradeMode.DECREMENT
        );
        String line = JournalCodec.encodeEnter(decrement);
        assertEquals(older + " DECREMENT", line);
        assertEquals(decrement, JournalCodec.decode(line).order());
        assertEquals(decrement, JournalCodec.decode(older + " DECREMENT").order());

        NewOrder explicitAllow = new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 6_500_000L, 1, "a:b", "DESK", SelfTradeMode.ALLOW
        );
        assertEquals(older, JournalCodec.encodeEnter(explicitAllow));
        assertEquals(explicitAllow, JournalCodec.decode(older + " ALLOW").order());
    }

    @Test
    void theSameCommandEncodesToTheSameBytes() {
        NewOrder order = new NewOrder("XAU-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC, 26_501L, 3, "gold", "DESK");
        assertEquals(JournalCodec.encodeEnter(order), JournalCodec.encodeEnter(order));
        assertEquals(order, JournalCodec.decode(JournalCodec.encodeEnter(order)).order());
    }

    private static void assertFormat(String message, String line) {
        JournalFormatException error = assertThrows(JournalFormatException.class, () -> JournalCodec.decode(line));
        assertEquals(message, error.getMessage());
    }
}
