package exchange.ingress;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MatchingHandlerTest {
    private final MatchingHandler handler = new MatchingHandler();

    @Test
    void theBookAppliesTheDecodedOrderRatherThanTheClaim() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        IngressEvent event = new IngressEvent();
        event.prepare(1);
        event.enter(order(Side.BUY, 10_000L, 1, "claim", "DESK"));
        event.installEnter(order(Side.SELL, 10_100L, 2, "decoded", "TAKER"));

        handler.apply(engine, event);

        assertEquals(10_100L, event.matchResult().order().priceTicks());
        assertEquals(2L, event.matchResult().order().quantity());
        assertEquals("decoded", event.matchResult().order().clientOrderId());
        assertEquals("TAKER", event.matchResult().order().accountId());
        assertEquals(Side.SELL, event.matchResult().order().side());
        assertEquals(1, engine.depth("BTC-USD", 5).asks().size());
        assertEquals(0, engine.depth("BTC-USD", 5).bids().size());
        assertEquals(10_100L, engine.depth("BTC-USD", 5).asks().get(0).priceTicks());
        assertEquals(2L, engine.depth("BTC-USD", 5).asks().get(0).quantity());
    }

    @Test
    void anEnterThatWasNotDecodedDoesNotReachTheBook() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        IngressEvent event = new IngressEvent();
        event.prepare(1);
        event.enter(order(Side.BUY, 10_000L, 1, "claim", "DESK"));

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> handler.apply(engine, event));
        assertEquals("enter was not unmarshalled", error.getMessage());
        assertEquals(0, engine.depth("BTC-USD", 5).bids().size());
        assertEquals(0, engine.depth("BTC-USD", 5).asks().size());
    }

    @Test
    void aCancelUsesTheDecodedId() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        long id = engine.submit(order(Side.BUY, 10_000L, 1, "rest", "DESK")).order().id();
        IngressEvent event = new IngressEvent();
        event.prepare(2);
        event.cancel(id + 40);
        event.installCancel(id);

        handler.apply(engine, event);

        assertEquals(id, event.matchResult().order().id());
        assertEquals("CANCELLED", event.matchResult().order().status().name());
        assertEquals(0, engine.depth("BTC-USD", 5).bids().size());
    }

    @Test
    void aCancelThatWasNotDecodedLeavesTheOrderWorking() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        long id = engine.submit(order(Side.BUY, 10_000L, 1, "rest", "DESK")).order().id();
        IngressEvent event = new IngressEvent();
        event.prepare(2);
        event.cancel(id);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> handler.apply(engine, event));
        assertEquals("cancel was not unmarshalled", error.getMessage());
        assertEquals(1, engine.depth("BTC-USD", 5).bids().size());
        assertThrows(IllegalArgumentException.class, () -> event.installCancel(0));
        assertThrows(MatchingException.class, () -> {
            event.installCancel(id + 9);
            handler.apply(engine, event);
        });
        assertEquals(1, engine.depth("BTC-USD", 5).bids().size());
    }

    private static NewOrder order(Side side, long priceTicks, long quantity, String clientOrderId, String accountId) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                priceTicks,
                quantity,
                clientOrderId,
                accountId
        );
    }
}
