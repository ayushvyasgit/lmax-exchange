package exchange.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderValidatorTest {
    private final Instrument bitcoin = InstrumentRegistry.defaults().find("BTC-USD").orElseThrow();
    private final Instrument gold = InstrumentRegistry.defaults().find("XAU-USD").orElseThrow();
    private final Instrument oil = new Instrument("OIL-USD", "Oil", 2, 1, 10);

    @Test
    void acceptsATickAlignedLimitAndAMarketWithoutAPrice() {
        assertTrue(OrderValidator.validate(limit("BTC-USD", bitcoin, "100.50", 3, "desk-1"), bitcoin).isEmpty());
        assertTrue(OrderValidator.validate(
                new NewOrder("BTC-USD", Side.SELL, OrderType.MARKET, TimeInForce.IOC, null, 1, null),
                bitcoin
        ).isEmpty());
    }

    @Test
    void rejectsAnOffTickGoldPriceAndAMissingLimitPrice() {
        assertEquals(RejectReason.INVALID_PRICE,
                OrderValidator.validate(limit("XAU-USD", gold, "2650.01", 1, null), gold).orElseThrow());
        assertTrue(OrderValidator.validate(limit("XAU-USD", gold, "2650.10", 1, null), gold).isEmpty());
        assertEquals(RejectReason.INVALID_PRICE, OrderValidator.validate(
                new NewOrder("BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, null, 1, null),
                bitcoin
        ).orElseThrow());
    }

    @Test
    void rejectsAMarketOrderThatCarriesAPrice() {
        assertEquals(RejectReason.INVALID_PRICE, OrderValidator.validate(
                new NewOrder("BTC-USD", Side.BUY, OrderType.MARKET, TimeInForce.IOC, 100L, 1, null),
                bitcoin
        ).orElseThrow());
    }

    @Test
    void rejectsQuantityThatBreaksTheLotOrTheCap() {
        assertEquals(RejectReason.INVALID_QUANTITY,
                OrderValidator.validate(limit("OIL-USD", oil, "70.00", 5, null), oil).orElseThrow());
        assertTrue(OrderValidator.validate(limit("OIL-USD", oil, "70.00", 10, null), oil).isEmpty());
        assertEquals(RejectReason.INVALID_QUANTITY, OrderValidator.validate(
                new NewOrder("BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 100L, 0, null),
                bitcoin
        ).orElseThrow());
        assertEquals(RejectReason.INVALID_QUANTITY, OrderValidator.validate(
                new NewOrder("BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 100L,
                        OrderValidator.MAX_QUANTITY + 1, null),
                bitcoin
        ).orElseThrow());
    }

    @Test
    void clientOrderIdMustBeVisibleAsciiWhenPresent() {
        assertEquals(RejectReason.INVALID_CLIENT_ORDER_ID, OrderValidator.validate(
                limit("BTC-USD", bitcoin, "100.00", 1, "has space"), bitcoin).orElseThrow());
        assertEquals(RejectReason.INVALID_CLIENT_ORDER_ID, OrderValidator.validate(
                limit("BTC-USD", bitcoin, "100.00", 1, "é"), bitcoin).orElseThrow());
        assertEquals(RejectReason.INVALID_CLIENT_ORDER_ID, OrderValidator.validate(
                limit("BTC-USD", bitcoin, "100.00", 1, "x".repeat(65)), bitcoin).orElseThrow());
        assertTrue(OrderValidator.validate(
                limit("BTC-USD", bitcoin, "100.00", 1, "  desk-1  "), bitcoin).isEmpty());
        assertTrue(OrderValidator.validate(
                limit("BTC-USD", bitcoin, "100.00", 1, "   "), bitcoin).isEmpty());
    }

    @Test
    void canonicalClientOrderIdTrimsAndDropsBlanks() {
        assertEquals("desk-1", OrderValidator.canonicalClientOrderId(" desk-1 "));
        assertNull(OrderValidator.canonicalClientOrderId("  "));
        assertNull(OrderValidator.canonicalClientOrderId(null));
        assertFalse(OrderValidator.isValidClientOrderId("bad id"));
        assertTrue(OrderValidator.isValidClientOrderId("desk-1"));
    }

    @Test
    void missingSideOrTypeIsAnInvalidOrder() {
        assertEquals(RejectReason.INVALID_ORDER, OrderValidator.validate(
                new NewOrder("BTC-USD", null, OrderType.LIMIT, TimeInForce.GTC, 100L, 1, null),
                bitcoin
        ).orElseThrow());
    }

    private static NewOrder limit(String symbol, Instrument instrument, String price, long quantity, String clientOrderId) {
        return new NewOrder(
                symbol,
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, instrument.priceScale()),
                quantity,
                clientOrderId
        );
    }
}
