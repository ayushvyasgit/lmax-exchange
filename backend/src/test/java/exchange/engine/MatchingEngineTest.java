package exchange.engine;

import exchange.domain.DepthLevel;
import exchange.domain.DepthSnapshot;
import exchange.domain.ExecType;
import exchange.domain.Instrument;
import exchange.domain.InstrumentRegistry;
import exchange.domain.NewOrder;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.RejectReason;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.domain.Trade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingEngineTest {
    private MatchingEngine engine;

    @BeforeEach
    void setUp() {
        engine = MatchingEngine.withDefaults();
    }

    @Test
    void limitOrderRestsOnAnEmptyBook() {
        MatchResult result = buy("100.00", 4);

        assertEquals(OrderStatus.NEW, result.order().status());
        assertEquals(4, result.order().leavesQuantity());
        assertEquals(List.of(ExecType.NEW), execTypes(result));
        assertTrue(result.trades().isEmpty());

        DepthSnapshot depth = engine.depth("btc-usd", 10);
        assertEquals(1, depth.bids().size());
        assertEquals(Price.parse("100.00", 2), depth.bids().get(0).priceTicks());
        assertEquals(4, depth.bids().get(0).quantity());
        assertEquals(1, depth.bids().get(0).orderCount());
        assertTrue(depth.asks().isEmpty());
        assertTrue(depth.sequence() > 0);
    }

    @Test
    void crossingLimitPrintsAtTheRestingPriceAndClearsTheLevel() {
        Order resting = sell("100.00", 5).order();
        MatchResult aggressor = buy("105.00", 5);

        assertEquals(OrderStatus.FILLED, aggressor.order().status());
        assertEquals(OrderStatus.FILLED, engine.find(resting.id()).orElseThrow().status());
        assertEquals(1, aggressor.trades().size());
        Trade trade = aggressor.trades().get(0);
        assertEquals(Price.parse("100.00", 2), trade.priceTicks());
        assertEquals(5, trade.quantity());
        assertEquals(resting.id(), trade.restingOrderId());
        assertEquals(aggressor.order().id(), trade.aggressorOrderId());
        assertEquals(Side.BUY, trade.aggressorSide());
        assertEquals(List.of(ExecType.NEW, ExecType.TRADE, ExecType.TRADE), execTypes(aggressor));
        assertTrue(engine.depth("BTC-USD", 5).bids().isEmpty());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
        assertEquals(trade.tradeId(), engine.trades("BTC-USD", 10).get(0).tradeId());
    }

    @Test
    void buyWalksAsksAndRestsTheUnfilledRemainder() {
        sell("100.00", 2);
        sell("101.00", 2);
        sell("103.00", 2);

        MatchResult buy = buy("102.00", 5);

        assertEquals(OrderStatus.PARTIALLY_FILLED, buy.order().status());
        assertEquals(4, buy.order().executedQuantity());
        assertEquals(1, buy.order().leavesQuantity());
        assertEquals(List.of(Price.parse("100.00", 2), Price.parse("101.00", 2)),
                buy.trades().stream().map(Trade::priceTicks).toList());
        assertEquals(List.of(2L, 2L), buy.trades().stream().map(Trade::quantity).toList());

        DepthSnapshot depth = engine.depth("BTC-USD", 10);
        assertEquals(List.of(level("102.00", 1, 1)), prices(depth.bids()));
        assertEquals(List.of(level("103.00", 2, 1)), prices(depth.asks()));
    }

    @Test
    void sellWalksBidsAtTheMakerPrice() {
        buy("100.00", 2);
        buy("99.00", 2);

        MatchResult sell = sell("99.00", 3);

        assertEquals(OrderStatus.FILLED, sell.order().status());
        assertEquals(List.of(Price.parse("100.00", 2), Price.parse("99.00", 2)),
                sell.trades().stream().map(Trade::priceTicks).toList());
        assertEquals(List.of(2L, 1L), sell.trades().stream().map(Trade::quantity).toList());
        DepthSnapshot depth = engine.depth("BTC-USD", 5);
        assertEquals(List.of(level("99.00", 1, 1)), prices(depth.bids()));
        assertTrue(depth.asks().isEmpty());
    }

    @Test
    void aBuyDoesNotLiftAnAskAboveItsLimit() {
        sell("101.00", 1);
        buy("100.00", 1);

        DepthSnapshot depth = engine.depth("BTC-USD", 5);
        assertEquals(List.of(level("100.00", 1, 1)), prices(depth.bids()));
        assertEquals(List.of(level("101.00", 1, 1)), prices(depth.asks()));
        assertTrue(engine.trades("BTC-USD", 5).isEmpty());
    }

    @Test
    void betterPriceHasPriorityOverAnEarlierWorsePrice() {
        Order atOneHundred = buy("100.00", 1).order();
        buy("99.00", 5);

        MatchResult sell = sell("99.00", 1);

        assertEquals(atOneHundred.id(), sell.trades().get(0).restingOrderId());
        assertEquals(Price.parse("100.00", 2), sell.trades().get(0).priceTicks());
        assertEquals(List.of(level("99.00", 5, 1)), prices(engine.depth("BTC-USD", 5).bids()));
    }

    @Test
    void earlierOrderAtTheSamePriceIsFilledFirst() {
        Order first = sell("100.00", 1, "first").order();
        Order second = sell("100.00", 5, "second").order();

        MatchResult buy = buy("100.00", 2);

        assertEquals(List.of(first.id(), second.id()),
                buy.trades().stream().map(Trade::restingOrderId).toList());
        assertEquals(List.of(1L, 1L), buy.trades().stream().map(Trade::quantity).toList());
        Order remaining = engine.find(second.id()).orElseThrow();
        assertEquals(OrderStatus.PARTIALLY_FILLED, remaining.status());
        assertEquals(4, remaining.leavesQuantity());
        assertEquals(List.of(level("100.00", 4, 1)), prices(engine.depth("BTC-USD", 5).asks()));
    }

    @Test
    void cancelRemovesTheRemainderFromTheMiddleOfALevel() {
        Order head = sell("100.00", 2, "head").order();
        Order behind = sell("100.00", 5, "behind").order();

        MatchResult cancelled = engine.cancel(behind.id());
        assertEquals(OrderStatus.CANCELLED, cancelled.order().status());
        assertEquals(List.of(ExecType.CANCELLED), execTypes(cancelled));
        assertEquals(List.of(level("100.00", 2, 1)), prices(engine.depth("BTC-USD", 5).asks()));

        MatchResult buy = buy("100.00", 2);
        assertEquals(head.id(), buy.trades().get(0).restingOrderId());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
    }

    @Test
    void cancelOfTheHeadLeavesTheLaterOrderWorking() {
        Order head = buy("100.00", 2).order();
        Order behind = buy("100.00", 5).order();
        sell("100.00", 1);

        engine.cancel(head.id());
        Order live = engine.find(behind.id()).orElseThrow();
        assertEquals(5, live.leavesQuantity());
        assertEquals(List.of(level("100.00", 5, 1)), prices(engine.depth("BTC-USD", 5).bids()));

        MatchingException terminal = assertThrows(MatchingException.class, () -> engine.cancel(head.id()));
        assertEquals(MatchingException.Code.ORDER_NOT_WORKING, terminal.code());
        MatchingException missing = assertThrows(MatchingException.class, () -> engine.cancel(999));
        assertEquals(MatchingException.Code.UNKNOWN_ORDER, missing.code());
    }

    @Test
    void immediateOrCancelTakesWhatItCanAndDoesNotRest() {
        sell("100.00", 2);
        MatchResult missed = submit(Side.BUY, OrderType.LIMIT, TimeInForce.IOC, "99.00", 2, "miss");
        assertEquals(OrderStatus.REJECTED, missed.order().status());
        assertEquals(RejectReason.NO_LIQUIDITY, missed.order().rejectReason());
        assertEquals(List.of(level("100.00", 2, 1)), prices(engine.depth("BTC-USD", 5).asks()));

        MatchResult partial = submit(Side.BUY, OrderType.LIMIT, TimeInForce.IOC, "100.00", 5, "take");
        assertEquals(OrderStatus.EXPIRED, partial.order().status());
        assertEquals(2, partial.order().executedQuantity());
        assertEquals(3, partial.order().leavesQuantity());
        assertEquals(List.of(ExecType.NEW, ExecType.TRADE, ExecType.TRADE, ExecType.EXPIRED), execTypes(partial));
        assertTrue(engine.depth("BTC-USD", 5).bids().isEmpty());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
    }

    @Test
    void fillOrKillDoesNothingUnlessTheWholeQuantityCrosses() {
        sell("100.00", 2, "a");
        sell("101.00", 2, "b");
        DepthSnapshot before = engine.depth("BTC-USD", 5);

        MatchResult rejected = submit(Side.BUY, OrderType.LIMIT, TimeInForce.FOK, "102.00", 5, "too-big");
        assertEquals(RejectReason.FOK_NOT_FILLABLE, rejected.order().rejectReason());
        assertTrue(rejected.trades().isEmpty());
        assertEquals(before.bids(), engine.depth("BTC-USD", 5).bids());
        assertEquals(before.asks(), engine.depth("BTC-USD", 5).asks());

        MatchResult filled = submit(Side.BUY, OrderType.LIMIT, TimeInForce.FOK, "102.00", 4, "exact");
        assertEquals(OrderStatus.FILLED, filled.order().status());
        assertEquals(4, filled.trades().stream().mapToLong(Trade::quantity).sum());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
    }

    @Test
    void marketOrderSweepsEveryPriceAndNeverRests() {
        assertEquals(RejectReason.NO_LIQUIDITY, submit(
                Side.BUY, OrderType.MARKET, TimeInForce.IOC, null, 1, "empty").order().rejectReason());

        sell("100.00", 1);
        sell("105.00", 1);
        MatchResult sweep = submit(Side.BUY, OrderType.MARKET, TimeInForce.GTC, null, 2, "sweep");
        assertEquals(OrderStatus.FILLED, sweep.order().status());
        assertEquals(List.of(Price.parse("100.00", 2), Price.parse("105.00", 2)),
                sweep.trades().stream().map(Trade::priceTicks).toList());

        sell("100.00", 1, "left");
        MatchResult remainder = submit(Side.BUY, OrderType.MARKET, TimeInForce.GTC, null, 3, "rest-no");
        assertEquals(OrderStatus.EXPIRED, remainder.order().status());
        assertEquals(1, remainder.order().executedQuantity());
        assertTrue(engine.depth("BTC-USD", 5).bids().isEmpty());
    }

    @Test
    void fillOrKillMarketRejectsInsteadOfPrintingAPartialSweep() {
        sell("100.00", 1);
        sell("130.00", 1);
        MatchResult rejected = submit(Side.BUY, OrderType.MARKET, TimeInForce.FOK, null, 3, "fok-mkt");

        assertEquals(RejectReason.FOK_NOT_FILLABLE, rejected.order().rejectReason());
        assertEquals(2, engine.depth("BTC-USD", 5).asks().size());
        assertTrue(engine.trades("BTC-USD", 5).isEmpty());
    }

    @Test
    void booksForDifferentSymbolsDoNotCross() {
        buy("100.00", 2);
        MatchResult ether = engine.submit(new NewOrder(
                "eth-usd", Side.SELL, OrderType.LIMIT, TimeInForce.GTC, Price.parse("100.00", 2), 2, null));

        assertEquals(OrderStatus.NEW, ether.order().status());
        assertEquals("ETH-USD", ether.order().symbol());
        assertEquals(1, engine.depth("BTC-USD", 5).bids().size());
        assertTrue(engine.depth("ETH-USD", 5).bids().isEmpty());
        assertEquals(1, engine.depth("ETH-USD", 5).asks().size());
        assertTrue(engine.trades("BTC-USD", 5).isEmpty());
    }

    @Test
    void clientOrderIdIsUniquePerSymbolAndDoesNotBurnAnIdOnConflict() {
        MatchResult first = buy("100.00", 1, " desk ");
        assertEquals("desk", first.order().clientOrderId());
        MatchingException duplicate = assertThrows(MatchingException.class, () -> buy("101.00", 1, "desk"));
        assertEquals(MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID, duplicate.code());

        MatchResult next = buy("102.00", 1, null);
        assertEquals(first.order().id() + 1, next.order().id());

        MatchResult otherBook = engine.submit(new NewOrder(
                "ETH-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, Price.parse("10.00", 2), 1, "desk"));
        assertEquals(OrderStatus.NEW, otherBook.order().status());
    }

    @Test
    void rejectedOrdersAreStoredAndTheirClientIdCannotBeReused() {
        MatchResult rejected = engine.submit(new NewOrder(
                "XAU-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, Price.parse("2650.01", 2), 1, "gold-1"));
        assertEquals(RejectReason.INVALID_PRICE, rejected.order().rejectReason());
        assertEquals(rejected.order(), engine.find(rejected.order().id()).orElseThrow());
        assertTrue(engine.depth("XAU-USD", 5).bids().isEmpty());

        assertThrows(MatchingException.class, () -> engine.submit(new NewOrder(
                "XAU-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, Price.parse("2650.10", 2), 1, "gold-1")));

        MatchResult accepted = engine.submit(new NewOrder(
                "XAU-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, Price.parse("2650.10", 2), 1, "gold-2"));
        assertEquals(OrderStatus.NEW, accepted.order().status());
        assertEquals(Price.parse("2650.10", 2), engine.depth("XAU-USD", 5).bids().get(0).priceTicks());
    }

    @Test
    void oddLotsAreRejectedAndDoNotRest() {
        MatchingEngine oil = new MatchingEngine(new InstrumentRegistry(List.of(
                new Instrument("OIL-USD", "Oil", 2, 1, 10))));
        MatchResult rejected = oil.submit(new NewOrder(
                "OIL-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, Price.parse("70.00", 2), 5, null));

        assertEquals(RejectReason.INVALID_QUANTITY, rejected.order().rejectReason());
        assertTrue(oil.depth("OIL-USD", 5).bids().isEmpty());
        assertEquals(List.of(rejected.order().id()), oil.orders("OIL-USD", false).stream().map(Order::id).toList());
        assertTrue(oil.orders("OIL-USD", true).isEmpty());
    }

    @Test
    void depthAggregatesAPriceAndKeepsTheBestLevelFirst() {
        buy("100.00", 2);
        buy("100.00", 3);
        buy("99.00", 4);

        DepthSnapshot top = engine.depth("BTC-USD", 1);
        assertEquals(List.of(level("100.00", 5, 2)), prices(top.bids()));

        DepthSnapshot both = engine.depth("BTC-USD", 10);
        assertEquals(List.of(level("100.00", 5, 2), level("99.00", 4, 1)), prices(both.bids()));
    }

    @Test
    void tradeTapeIsNewestFirstAndDropsTheOldestPrints() {
        int prints = OrderBook.MAX_TRADES + 5;
        for (int i = 0; i < prints; i++) {
            sell("100.00", 1, "s" + i);
            buy("100.00", 1, "b" + i);
        }

        List<Trade> tape = engine.trades("BTC-USD", 1_000);
        assertEquals(OrderBook.MAX_TRADES, tape.size());
        assertEquals(prints, tape.get(0).tradeId());
        assertEquals(prints - OrderBook.MAX_TRADES + 1, tape.get(tape.size() - 1).tradeId());
        assertEquals(1, engine.trades("BTC-USD", 1).size());
    }

    @Test
    void theSameCommandsProduceTheSameTradesAndIds() {
        assertEquals(script(MatchingEngine.withDefaults()), script(MatchingEngine.withDefaults()));
    }

    @Test
    void unknownSymbolAndNonPositiveQuantityAreRejectedBeforeAnOrderExists() {
        MatchingException unknown = assertThrows(MatchingException.class, () -> engine.submit(new NewOrder(
                "DOGE-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 100L, 1, null)));
        assertEquals(MatchingException.Code.UNKNOWN_INSTRUMENT, unknown.code());
        assertThrows(IllegalArgumentException.class, () -> buy("100.00", 0));
        assertThrows(IllegalArgumentException.class, () -> engine.depth("BTC-USD", 0));
        assertTrue(engine.find(1).isEmpty());
    }

    @Test
    void workingOrdersStaySortedAndAPartialMakerRemainsFindable() {
        Order bid = buy("100.00", 10, "bid").order();
        buy("99.00", 1, "lower");
        sell("100.00", 4, "hit");

        Order live = engine.find(bid.id()).orElseThrow();
        assertEquals(6, live.leavesQuantity());
        assertEquals(OrderStatus.PARTIALLY_FILLED, live.status());
        assertEquals(List.of(bid.id(), bid.id() + 1),
                engine.orders("BTC-USD", true).stream().map(Order::id).toList());
    }

    private static List<MatchResult> script(MatchingEngine engine) {
        List<MatchResult> results = new ArrayList<>();
        results.add(engine.submit(order(Side.SELL, "101.00", 3, "s1")));
        results.add(engine.submit(order(Side.SELL, "101.00", 2, "s2")));
        results.add(engine.submit(order(Side.BUY, "101.00", 4, "b1")));
        results.add(engine.cancel(results.get(1).order().id()));
        results.add(engine.submit(order(Side.BUY, "99.00", 8, "b2")));
        results.add(engine.submit(new NewOrder(
                "BTC-USD", Side.SELL, OrderType.MARKET, TimeInForce.IOC, null, 5, "m1")));
        return results;
    }

    private static NewOrder order(Side side, String price, long quantity, String clientOrderId) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, 2),
                quantity,
                clientOrderId
        );
    }

    private MatchResult buy(String price, long quantity) {
        return buy(price, quantity, null);
    }

    private MatchResult buy(String price, long quantity, String clientOrderId) {
        return submit(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, price, quantity, clientOrderId);
    }

    private MatchResult sell(String price, long quantity) {
        return sell(price, quantity, null);
    }

    private MatchResult sell(String price, long quantity, String clientOrderId) {
        return submit(Side.SELL, OrderType.LIMIT, TimeInForce.GTC, price, quantity, clientOrderId);
    }

    private MatchResult submit(Side side, OrderType type, TimeInForce timeInForce, String price, long quantity, String clientOrderId) {
        Long ticks = price == null ? null : Price.parse(price, 2);
        return engine.submit(new NewOrder("BTC-USD", side, type, timeInForce, ticks, quantity, clientOrderId));
    }

    private static List<ExecType> execTypes(MatchResult result) {
        return result.reports().stream().map(report -> report.execType()).toList();
    }

    private static List<List<Long>> prices(List<DepthLevel> levels) {
        return levels.stream()
                .map(level -> List.of(level.priceTicks(), level.quantity(), (long) level.orderCount()))
                .toList();
    }

    private static List<Long> level(String price, long quantity, int orderCount) {
        return List.of(Price.parse(price, 2), quantity, (long) orderCount);
    }
}
