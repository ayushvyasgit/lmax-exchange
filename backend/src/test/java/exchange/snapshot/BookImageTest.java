package exchange.snapshot;

import exchange.domain.DepthSnapshot;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Position;
import exchange.domain.RejectReason;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.domain.Trade;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookImageTest {
    @Test
    void anEmptyImageIsTheOrigin() {
        BookImage image = BookImage.empty();
        assertTrue(image.isEmpty());
        assertEquals(0, image.workingCount());
        assertEquals(0, image.tradeCount());
        assertNull(image.order(1));
        assertEquals(0, image.depth("BTC-USD").sequence());
        assertTrue(image.depth("BTC-USD").bids().isEmpty());
        assertNull(image.lastTradePrice("BTC-USD"));
    }

    @Test
    void depthAggregatesALevelAndKeepsTheBetterPriceFirst() {
        Order first = limit(1, Side.BUY, 10_000, 4, 0, OrderStatus.NEW, 1);
        Order second = limit(2, Side.BUY, 10_000, 5, 0, OrderStatus.NEW, 2);
        Order worse = limit(3, Side.BUY, 9_900, 1, 0, OrderStatus.NEW, 3);
        Order ask = limit(4, Side.SELL, 10_100, 2, 0, OrderStatus.NEW, 4);
        BookImage image = new BookImage(
                5,
                1,
                5,
                List.of(first, second, worse, ask),
                List.of(),
                List.of(new SymbolBook("BTC-USD", 4, List.of(1L, 2L, 3L, 4L), List.of()))
        );

        DepthSnapshot depth = image.depth("BTC-USD");
        assertEquals(4, depth.sequence());
        assertEquals(List.of(10_000L, 9_900L), depth.bids().stream().map(level -> level.priceTicks()).toList());
        assertEquals(9, depth.bids().get(0).quantity());
        assertEquals(2, depth.bids().get(0).orderCount());
        assertEquals(10_100L, depth.asks().get(0).priceTicks());
        assertEquals(first, image.order(1));
        assertEquals(4, image.workingCount());
    }

    @Test
    void aRejectSitsOnABookThatHasNothingResting() {
        Order rejected = new Order(
                1,
                "bad",
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.IOC,
                10_000L,
                1,
                0,
                OrderStatus.REJECTED,
                RejectReason.NO_LIQUIDITY,
                1,
                "TAKER"
        );
        BookImage image = new BookImage(
                2,
                1,
                2,
                List.of(rejected),
                List.of(),
                List.of(new SymbolBook("BTC-USD", 1, List.of(), List.of()))
        );
        assertEquals(0, image.workingCount());
        assertTrue(image.depth("BTC-USD").bids().isEmpty());
        assertEquals(1, image.depth("BTC-USD").sequence());
    }

    @Test
    void aPrintKeepsBothOrdersAndThePosition() {
        Order sell = limit(1, Side.SELL, 10_050, 4, 4, OrderStatus.FILLED, 1);
        Order buy = limit(2, Side.BUY, 10_050, 4, 4, OrderStatus.FILLED, 2);
        Trade trade = new Trade(1, "BTC-USD", 10_050, 4, 2, 1, Side.BUY, 3);
        Position desk = new Position("DESK", "BTC-USD", -4, 40_200, 10_050, 0, 0, 4, 1, 3);
        Position taker = new Position("TAKER", "BTC-USD", 4, 40_200, 10_050, 0, 4, 0, 1, 3);
        BookImage image = new BookImage(
                3,
                2,
                4,
                List.of(sell, buy),
                List.of(desk, taker),
                List.of(new SymbolBook("BTC-USD", 3, List.of(), List.of(trade)))
        );
        assertEquals(10_050L, image.lastTradePrice("BTC-USD"));
        assertEquals(1, image.tradeCount());
        assertEquals(0, image.depth("BTC-USD").bids().size());
    }

    @Test
    void bidsHaveToBeBestFirstAndOlderFirst() {
        Order first = limit(1, Side.BUY, 10_000, 1, 0, OrderStatus.NEW, 1);
        Order second = limit(2, Side.BUY, 10_000, 1, 0, OrderStatus.NEW, 2);
        List<Order> orders = List.of(first, second);
        assertThrows(IllegalArgumentException.class, () -> image(orders, List.of(2L, 1L), 2));
        Order worse = limit(2, Side.BUY, 9_900, 1, 0, OrderStatus.NEW, 2);
        assertThrows(IllegalArgumentException.class, () -> image(List.of(first, worse), List.of(2L, 1L), 2));
    }

    @Test
    void aBidCannotFollowAnAsk() {
        Order ask = limit(1, Side.SELL, 10_100, 1, 0, OrderStatus.NEW, 1);
        Order bid = limit(2, Side.BUY, 10_000, 1, 0, OrderStatus.NEW, 2);
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> image(List.of(ask, bid), List.of(1L, 2L), 2)
        );
        assertTrue(error.getMessage().contains("bid follows an ask"));
    }

    @Test
    void aWorkingOrderMustRestAndIdsMustBeContiguous() {
        Order working = limit(1, Side.BUY, 10_000, 1, 0, OrderStatus.NEW, 1);
        assertThrows(IllegalArgumentException.class, () -> image(List.of(working), List.of(), 1));
        Order skipped = limit(2, Side.BUY, 10_000, 1, 0, OrderStatus.NEW, 2);
        assertThrows(IllegalArgumentException.class, () -> new BookImage(
                3,
                1,
                3,
                List.of(skipped),
                List.of(),
                List.of(new SymbolBook("BTC-USD", 2, List.of(2L), List.of()))
        ));
    }

    @Test
    void aCursorBehindTheBookIsRejected() {
        Order working = limit(1, Side.BUY, 10_000, 1, 0, OrderStatus.NEW, 1);
        SymbolBook book = new SymbolBook("BTC-USD", 1, List.of(1L), List.of());
        assertThrows(IllegalArgumentException.class, () -> new BookImage(1, 1, 2, List.of(working), List.of(), List.of(book)));
        assertThrows(IllegalArgumentException.class, () -> new BookImage(2, 1, 1, List.of(working), List.of(), List.of(book)));
    }

    @Test
    void duplicateClientIdsAndUnsortedBooksAreRejected() {
        Order btc = new Order(
                1, "desk", "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                10_000L, 1, 0, OrderStatus.NEW, null, 1, "DESK");
        Order eth = new Order(
                2, "desk", "ETH-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                350_000L, 1, 0, OrderStatus.NEW, null, 2, "DESK");
        Order sameClient = new Order(
                2, "desk", "BTC-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC,
                10_100L, 1, 0, OrderStatus.NEW, null, 2, "TAKER");
        assertThrows(IllegalArgumentException.class, () -> new BookImage(
                3,
                1,
                3,
                List.of(btc, sameClient),
                List.of(),
                List.of(new SymbolBook("BTC-USD", 2, List.of(1L, 2L), List.of()))
        ));
        assertThrows(IllegalArgumentException.class, () -> new BookImage(
                3,
                1,
                3,
                List.of(btc, eth),
                List.of(),
                List.of(
                        new SymbolBook("ETH-USD", 2, List.of(2L), List.of()),
                        new SymbolBook("BTC-USD", 1, List.of(1L), List.of())
                )
        ));
    }

    @Test
    void aTradeMustNameOrdersOnThatBook() {
        Order sell = limit(1, Side.SELL, 10_000, 1, 1, OrderStatus.FILLED, 1);
        Order buy = limit(2, Side.BUY, 10_000, 1, 1, OrderStatus.FILLED, 2);
        Trade trade = new Trade(1, "ETH-USD", 10_000, 1, 2, 1, Side.BUY, 3);
        assertThrows(IllegalArgumentException.class, () -> new SymbolBook("BTC-USD", 3, List.of(), List.of(trade)));
        Trade named = new Trade(1, "BTC-USD", 10_000, 1, 9, 1, Side.BUY, 3);
        assertThrows(IllegalArgumentException.class, () -> new BookImage(
                3,
                2,
                4,
                List.of(sell, buy),
                List.of(),
                List.of(new SymbolBook("BTC-USD", 3, List.of(), List.of(named)))
        ));
    }

    private static BookImage image(List<Order> orders, List<Long> resting, long sequence) {
        return new BookImage(
                orders.size() + 1L,
                1,
                sequence + 1,
                orders,
                List.of(),
                List.of(new SymbolBook("BTC-USD", sequence, resting, List.of()))
        );
    }

    private static Order limit(
            long id,
            Side side,
            long price,
            long quantity,
            long executed,
            OrderStatus status,
            long sequence
    ) {
        return new Order(
                id,
                "desk-" + id,
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                price,
                quantity,
                executed,
                status,
                null,
                sequence,
                id % 2 == 0 ? "TAKER" : "DESK"
        );
    }
}
