package exchange.engine;

import exchange.domain.InstrumentRegistry;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingEngineImageTest {
    @Test
    void anUntouchedEngineIsAnEmptyImage() {
        BookImage image = MatchingEngine.withDefaults().image();
        assertEquals(BookImage.empty(), image);
        assertEquals(OrderBook.MAX_TRADES, SymbolBook.MAX_TRADES);
        assertThrows(UnsupportedOperationException.class, () -> image.orders().add(null));
        assertThrows(UnsupportedOperationException.class, () -> image.books().clear());
    }

    @Test
    void aPartialFillStaysAheadOfTheLaterOrderAtThatPrice() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        Order first = submit(engine, Side.BUY, "100.00", 10, "first").order();
        Order second = submit(engine, Side.BUY, "100.00", 5, "second").order();
        submit(engine, Side.BUY, "99.00", 2, "worse");
        submit(engine, Side.SELL, "100.00", 4, "hit");

        BookImage image = engine.image();
        SymbolBook book = image.book("BTC-USD");
        assertEquals(List.of(first.id(), second.id(), first.id() + 2), book.resting());
        Order head = image.order(first.id());
        assertEquals(OrderStatus.PARTIALLY_FILLED, head.status());
        assertEquals(6, head.leavesQuantity());
        assertEquals(engine.depth("BTC-USD", 10), image.depth("BTC-USD"));
        assertEquals(1, image.tradeCount());
        assertEquals(engine.trades("BTC-USD", 10).get(0).tradeId(), book.trades().get(0).tradeId());
        assertEquals(Price.parse("100.00", 2), image.lastTradePrice("BTC-USD"));
    }

    @Test
    void asksAreBestFirstAndASecondSymbolSortsAfterBitcoin() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        submit(engine, Side.SELL, "102.00", 1, "high");
        submit(engine, Side.SELL, "101.00", 2, "low");
        engine.submit(new NewOrder(
                "ETH-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                Price.parse("3500.00", 2), 3, "ether", "TAKER"));
        engine.submit(new NewOrder(
                "XAU-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                Price.parse("2650.10", 2), 1, "gold", "DESK"));

        BookImage image = engine.image();
        assertEquals(List.of("BTC-USD", "ETH-USD", "XAU-USD"),
                image.books().stream().map(SymbolBook::symbol).toList());
        SymbolBook bitcoin = image.book("BTC-USD");
        assertEquals(List.of(2L, 1L), bitcoin.resting());
        assertEquals(10100L, image.order(bitcoin.resting().get(0)).priceTicks());
        assertEquals(3, image.order(3).quantity());
        assertEquals("TAKER", image.order(3).accountId());
        assertEquals(265010L, image.order(4).priceTicks());
    }

    @Test
    void aTakeRecordsBothPositionsAndDropsTheOrdersFromTheBook() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        submit(engine, Side.SELL, "100.50", 4, "maker");
        submit(engine, Side.BUY, "100.50", 4, "taker", "TAKER");

        BookImage image = engine.image();
        assertTrue(image.book("BTC-USD").resting().isEmpty());
        assertEquals(1, image.book("BTC-USD").trades().size());
        assertEquals(List.of("DESK", "TAKER"), image.positions().stream().map(Position::accountId).toList());
        Position desk = image.positions().get(0);
        Position taker = image.positions().get(1);
        assertEquals(-4, desk.netQuantity());
        assertEquals(4, taker.netQuantity());
        assertEquals(desk.openCostTicks(), taker.openCostTicks());
        assertEquals(OrderStatus.FILLED, image.order(1).status());
        assertEquals(OrderStatus.FILLED, image.order(2).status());
        assertEquals(image, copy(engine).image());
    }

    @Test
    void aCancelAndARejectStayInTheImageAndOffTheBook() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        Order resting = submit(engine, Side.BUY, "99.00", 2, "keep").order();
        engine.cancel(resting.id());
        submit(engine, Side.BUY, "100.00", 1, "ioc", "TAKER", TimeInForce.IOC);

        BookImage image = engine.image();
        assertTrue(image.book("BTC-USD").resting().isEmpty());
        assertEquals(OrderStatus.CANCELLED, image.order(resting.id()).status());
        assertEquals(OrderStatus.REJECTED, image.order(2).status());
        assertTrue(image.book("BTC-USD").sequence() >= image.order(2).sequence());
        assertEquals(0, image.workingCount());
        assertNull(image.lastTradePrice("ETH-USD"));
    }

    @Test
    void aRoundTripKeepsTheFlatPosition() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        submit(engine, Side.SELL, "100.00", 2, "offer");
        submit(engine, Side.BUY, "100.00", 2, "open", "TAKER");
        submit(engine, Side.BUY, "101.00", 2, "bid");
        submit(engine, Side.SELL, "101.00", 2, "close", "TAKER");

        BookImage image = engine.image();
        assertEquals(2, image.positions().size());
        Position taker = image.positions().get(1);
        assertEquals("TAKER", taker.accountId());
        assertEquals(0, taker.netQuantity());
        assertEquals("FLAT", taker.exposure());
        assertTrue(taker.realizedPnlTicks() > 0);
        assertEquals(2, taker.tradeCount());
        assertEquals(0, image.positions().get(0).netQuantity());
        assertTrue(image.positions().get(0).realizedPnlTicks() < 0);
        assertEquals(engine.depth("BTC-USD", 5).sequence(), image.book("BTC-USD").sequence());
        assertTrue(image.book("BTC-USD").resting().isEmpty());
    }

    private static MatchingEngine copy(MatchingEngine engine) {
        MatchingEngine other = new MatchingEngine(new InstrumentRegistry(engine.instruments()));
        other.submit(order(Side.SELL, "100.50", 4, "maker"));
        other.submit(order(Side.BUY, "100.50", 4, "taker", "TAKER"));
        return other;
    }

    private static MatchResult submit(MatchingEngine engine, Side side, String price, long quantity, String client) {
        return submit(engine, side, price, quantity, client, "DESK");
    }

    private static MatchResult submit(
            MatchingEngine engine,
            Side side,
            String price,
            long quantity,
            String client,
            String account
    ) {
        return submit(engine, side, price, quantity, client, account, TimeInForce.GTC);
    }

    private static MatchResult submit(
            MatchingEngine engine,
            Side side,
            String price,
            long quantity,
            String client,
            String account,
            TimeInForce timeInForce
    ) {
        return engine.submit(order(side, price, quantity, client, account, timeInForce));
    }

    private static NewOrder order(Side side, String price, long quantity, String client) {
        return order(side, price, quantity, client, "DESK", TimeInForce.GTC);
    }

    private static NewOrder order(Side side, String price, long quantity, String client, String account) {
        return order(side, price, quantity, client, account, TimeInForce.GTC);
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
                Price.parse(price, 2),
                quantity,
                client,
                account
        );
    }
}
