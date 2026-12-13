package exchange.engine;

import exchange.domain.NewOrder;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Position;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.snapshot.BookImage;
import exchange.snapshot.SymbolBook;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingEngineInstallTest {
    @Test
    void anEmptyImageInstallsAsAnEmptyEngine() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        engine.install(BookImage.empty());
        assertEquals(BookImage.empty(), engine.image());
    }

    @Test
    void aCapturedBookRoundTripsAndDoesNotPublish() {
        MatchingEngine source = traded();
        BookImage image = source.image();
        MatchingEngine restored = MatchingEngine.withDefaults();
        AtomicInteger published = new AtomicInteger();
        restored.setMarketListener((engine, update) -> published.incrementAndGet());
        restored.install(image);

        assertEquals(0, published.get());
        assertEquals(image, restored.image());
        assertEquals(source.depth("BTC-USD", 10), restored.depth("BTC-USD", 10));
        assertEquals(source.trades("BTC-USD", 10), restored.trades("BTC-USD", 10));
        assertEquals(source.positions("DESK"), restored.positions("DESK"));
        assertEquals(source.positions("TAKER"), restored.positions("TAKER"));
    }

    @Test
    void theRestoredHeadIsStillFilledBeforeTheLaterOrder() {
        MatchingEngine source = MatchingEngine.withDefaults();
        Order first = limit(source, Side.BUY, "100.00", 10, "first").order();
        Order second = limit(source, Side.BUY, "100.00", 5, "second").order();
        limit(source, Side.SELL, "100.00", 4, "hit");
        assertEquals(OrderStatus.PARTIALLY_FILLED, source.find(first.id()).orElseThrow().status());

        MatchingEngine restored = MatchingEngine.withDefaults();
        restored.install(source.image());
        MatchResult fromSource = limit(source, Side.SELL, "100.00", 6, "finish");
        MatchResult fromRestored = limit(restored, Side.SELL, "100.00", 6, "finish");

        assertEquals(fromSource.order().id(), fromRestored.order().id());
        assertEquals(fromSource.trades().get(0).tradeId(), fromRestored.trades().get(0).tradeId());
        assertEquals(first.id(), fromRestored.trades().get(0).restingOrderId());
        assertEquals(OrderStatus.FILLED, restored.find(first.id()).orElseThrow().status());
        assertEquals(OrderStatus.NEW, restored.find(second.id()).orElseThrow().status());
        assertEquals(5, restored.find(second.id()).orElseThrow().leavesQuantity());
        assertEquals(source.image(), restored.image());
    }

    @Test
    void cursorsClientIdsAndCancelsContinue() {
        MatchingEngine source = traded();
        long filledId = source.orders("BTC-USD", false).get(0).id();
        MatchingEngine restored = MatchingEngine.withDefaults();
        restored.install(source.image());

        MatchingException duplicate = assertThrows(MatchingException.class,
                () -> limit(restored, Side.BUY, "90.00", 1, "maker"));
        assertEquals(MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID, duplicate.code());
        MatchingException notWorking = assertThrows(MatchingException.class, () -> restored.cancel(filledId));
        assertEquals(MatchingException.Code.ORDER_NOT_WORKING, notWorking.code());

        Order opened = limit(restored, Side.BUY, "99.00", 3, "again", "TAKER").order();
        assertEquals(source.image().nextOrderId(), opened.id());
        MatchResult cancelled = restored.cancel(opened.id());
        assertEquals(OrderStatus.CANCELLED, cancelled.order().status());
        assertEquals(OrderStatus.CANCELLED, restored.find(opened.id()).orElseThrow().status());

        MatchingEngine continued = traded();
        limit(continued, Side.BUY, "99.00", 3, "again", "TAKER");
        continued.cancel(continued.image().order(opened.id()).id());
        assertEquals(continued.image(), restored.image());
    }

    @Test
    void aRestoredLongClosesAtTheSamePnl() {
        MatchingEngine source = MatchingEngine.withDefaults();
        limit(source, Side.SELL, "100.00", 2, "offer");
        limit(source, Side.BUY, "100.00", 2, "open", "TAKER");
        MatchingEngine restored = MatchingEngine.withDefaults();
        restored.install(source.image());

        limit(source, Side.BUY, "101.00", 2, "bid");
        limit(source, Side.SELL, "101.00", 2, "close", "TAKER");
        limit(restored, Side.BUY, "101.00", 2, "bid");
        limit(restored, Side.SELL, "101.00", 2, "close", "TAKER");

        assertEquals(source.image(), restored.image());
        Position taker = restored.positions("TAKER").get(0);
        assertEquals(0, taker.netQuantity());
        assertTrue(taker.realizedPnlTicks() > 0);
        assertEquals(source.positions("DESK"), restored.positions("DESK"));
    }

    @Test
    void installRefusesABookThatAlreadyMoved() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        limit(engine, Side.BUY, "100.00", 1, "live");
        BookImage image = engine.image();
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> engine.install(BookImage.empty()));
        assertEquals("the engine is not empty", error.getMessage());
        assertEquals(image, engine.image());
    }

    @Test
    void installRefusesAnUnknownSymbolAndLeavesTheEngineEmpty() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        Order doge = new Order(
                1, "doge", "DOGE-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                10_000L, 1, 0, OrderStatus.NEW, null, 1, "DESK");
        BookImage image = new BookImage(
                2, 1, 2, java.util.List.of(doge), java.util.List.of(),
                java.util.List.of(new SymbolBook("DOGE-USD", 1, java.util.List.of(1L), java.util.List.of())));
        assertThrows(IllegalArgumentException.class, () -> engine.install(image));
        assertEquals(BookImage.empty(), engine.image());
    }

    private static MatchingEngine traded() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        limit(engine, Side.SELL, "100.50", 4, "maker");
        limit(engine, Side.BUY, "100.50", 4, "taker", "TAKER");
        return engine;
    }

    private static MatchResult limit(MatchingEngine engine, Side side, String price, long quantity, String client) {
        return limit(engine, side, price, quantity, client, "DESK");
    }

    private static MatchResult limit(
            MatchingEngine engine,
            Side side,
            String price,
            long quantity,
            String client,
            String account
    ) {
        return engine.submit(new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, 2),
                quantity,
                client,
                account
        ));
    }
}
