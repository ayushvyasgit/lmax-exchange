package exchange.engine;

import exchange.domain.ExecType;
import exchange.domain.ExecutionReport;
import exchange.domain.NewOrder;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Position;
import exchange.domain.Price;
import exchange.domain.RejectReason;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.journal.JournalCodec;
import exchange.snapshot.BookImage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingEngineSelfTradeTest {
    private final MatchingEngine engine = MatchingEngine.withDefaults();

    @Test
    void anExplicitAllowStillPrintsAndNetsTheSameAccount() {
        engine.submit(limit(Side.SELL, "100.00", 3, "offer", "DESK", SelfTradeMode.ALLOW));
        MatchResult hit = engine.submit(limit(Side.BUY, "100.00", 3, "lift", "DESK", SelfTradeMode.ALLOW));

        assertEquals(OrderStatus.FILLED, hit.order().status());
        assertEquals(1, hit.trades().size());
        assertEquals(3, hit.trades().get(0).quantity());
        assertEquals(1, engine.trades("BTC-USD", 10).size());
        Position flat = engine.position("DESK", "BTC-USD").orElseThrow();
        assertTrue(flat.isFlat());
        assertEquals(2, flat.tradeCount());
        assertEquals(0, flat.realizedPnlTicks());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
    }

    @Test
    void anotherAccountStillTradesWhenPreventionIsSet() {
        engine.submit(limit(Side.SELL, "100.00", 2, "offer", "DESK", SelfTradeMode.ALLOW));
        MatchResult taken = engine.submit(limit(Side.BUY, "100.00", 2, "lift", "TAKER", SelfTradeMode.CANCEL_BOTH));

        assertEquals(OrderStatus.FILLED, taken.order().status());
        assertEquals(1, taken.trades().size());
        assertEquals(0, taken.order().preventedQuantity());
        assertEquals(2, engine.position("TAKER", "BTC-USD").orElseThrow().netQuantity());
        assertEquals(-2, engine.position("DESK", "BTC-USD").orElseThrow().netQuantity());
        assertEquals(SelfTradeMode.CANCEL_BOTH, taken.order().prevention());
    }

    @Test
    void cancelRestingRemovesOwnQuotesThenPrintsTheNextPrice() {
        engine.submit(limit(Side.SELL, "100.00", 2, "own", "DESK", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "101.00", 3, "other", "TAKER", SelfTradeMode.ALLOW));

        MatchResult hit = engine.submit(limit(Side.BUY, "101.00", 4, "lift", "DESK", SelfTradeMode.CANCEL_RESTING));

        assertEquals(OrderStatus.PARTIALLY_FILLED, hit.order().status());
        assertEquals(1, hit.order().leavesQuantity());
        assertEquals(1, hit.trades().size());
        assertEquals(Price.parse("101.00", 2), hit.trades().get(0).priceTicks());
        assertEquals(3, hit.trades().get(0).quantity());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertEquals(2, engine.find(1).orElseThrow().preventedQuantity());
        assertEquals(OrderStatus.FILLED, engine.find(2).orElseThrow().status());
        assertEquals(1, engine.depth("BTC-USD", 5).bids().get(0).quantity());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
        assertEquals(3, engine.position("DESK", "BTC-USD").orElseThrow().netQuantity());
        assertEquals(-3, engine.position("TAKER", "BTC-USD").orElseThrow().netQuantity());

        List<ExecType> types = hit.reports().stream().map(ExecutionReport::execType).toList();
        assertEquals(List.of(ExecType.NEW, ExecType.PREVENTED, ExecType.TRADE, ExecType.TRADE), types);
        assertEquals(SelfTradePlan.RESTING_CANCELLED, hit.reports().get(1).text());
        assertEquals(1, hit.reports().get(1).orderId());
    }

    @Test
    void cancelRestingKeepsTheOtherAccountAtTheSamePriceInTimeOrder() {
        engine.submit(limit(Side.SELL, "100.00", 1, "desk-old", "DESK", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "100.00", 1, "taker", "TAKER", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "100.00", 1, "desk-new", "DESK", SelfTradeMode.ALLOW));

        MatchResult hit = engine.submit(limit(Side.BUY, "100.00", 1, "lift", "DESK", SelfTradeMode.CANCEL_RESTING));

        assertEquals(OrderStatus.FILLED, hit.order().status());
        assertEquals(2, hit.trades().get(0).restingOrderId());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertEquals(OrderStatus.FILLED, engine.find(2).orElseThrow().status());
        assertEquals(OrderStatus.NEW, engine.find(3).orElseThrow().status());
        assertEquals(1, engine.depth("BTC-USD", 5).asks().get(0).orderCount());
        assertEquals(1, engine.depth("BTC-USD", 5).asks().get(0).quantity());
    }

    @Test
    void cancelAggressorStopsAndLeavesTheRestingOrder() {
        long resting = engine.submit(limit(Side.SELL, "100.00", 5, "own", "DESK", SelfTradeMode.ALLOW)).order().id();
        engine.submit(limit(Side.SELL, "100.00", 5, "behind", "TAKER", SelfTradeMode.ALLOW));

        MatchResult stopped = engine.submit(limit(Side.BUY, "100.00", 4, "lift", "DESK", SelfTradeMode.CANCEL_AGGRESSOR));

        assertEquals(OrderStatus.CANCELLED, stopped.order().status());
        assertEquals(4, stopped.order().preventedQuantity());
        assertEquals(0, stopped.trades().size());
        assertTrue(engine.position("DESK", "BTC-USD").isEmpty());
        assertEquals(OrderStatus.NEW, engine.find(resting).orElseThrow().status());
        assertEquals(5, engine.find(resting).orElseThrow().leavesQuantity());
        assertEquals(2, engine.depth("BTC-USD", 5).asks().get(0).orderCount());
        assertEquals(ExecType.PREVENTED, stopped.reports().get(1).execType());
        assertEquals(SelfTradePlan.AGGRESSOR_CANCELLED, stopped.reports().get(1).text());
        assertEquals(SelfTradeMode.CANCEL_AGGRESSOR, stopped.order().prevention());
    }

    @Test
    void cancelBothRemovesTheRestingOrderAndTheAggressor() {
        engine.submit(limit(Side.SELL, "100.50", 2, "own", "TAKER", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "100.50", 2, "behind", "DESK", SelfTradeMode.ALLOW));

        MatchResult stopped = engine.submit(limit(Side.BUY, "101.00", 3, "lift", "TAKER", SelfTradeMode.CANCEL_BOTH));

        assertEquals(OrderStatus.CANCELLED, stopped.order().status());
        assertEquals(3, stopped.order().preventedQuantity());
        assertEquals(0, stopped.trades().size());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertEquals(2, engine.find(1).orElseThrow().preventedQuantity());
        assertEquals(OrderStatus.NEW, engine.find(2).orElseThrow().status());
        assertEquals(1, engine.depth("BTC-USD", 5).asks().size());
        assertEquals(2, engine.depth("BTC-USD", 5).asks().get(0).quantity());
        assertTrue(engine.allPositions().isEmpty());
        assertEquals(SelfTradePlan.RESTING_CANCELLED, stopped.reports().get(1).text());
        assertEquals(SelfTradePlan.AGGRESSOR_CANCELLED, stopped.reports().get(2).text());
    }

    @Test
    void decrementShrinksBothOrdersAndPrintsNothing() {
        engine.submit(limit(Side.SELL, "100.00", 10, "own", "DESK", SelfTradeMode.ALLOW));
        MatchResult hit = engine.submit(limit(Side.BUY, "100.00", 4, "lift", "DESK", SelfTradeMode.DECREMENT));

        assertEquals(OrderStatus.CANCELLED, hit.order().status());
        assertEquals(4, hit.order().preventedQuantity());
        assertEquals(0, hit.trades().size());
        Order resting = engine.find(1).orElseThrow();
        assertEquals(OrderStatus.NEW, resting.status());
        assertEquals(4, resting.preventedQuantity());
        assertEquals(6, resting.leavesQuantity());
        assertEquals(6, engine.depth("BTC-USD", 5).asks().get(0).quantity());
        assertEquals(1, engine.depth("BTC-USD", 5).asks().get(0).orderCount());
        assertTrue(engine.allPositions().isEmpty());
        assertEquals(2, hit.reports().stream().filter(report -> report.execType() == ExecType.PREVENTED).count());
        assertEquals(hit.reports().get(1).sequence(), hit.reports().get(2).sequence());
        assertEquals(SelfTradePlan.DECREMENTED, hit.reports().get(1).text());
    }

    @Test
    void decrementThenADifferentAccountTradesOnlyTheRemainder() {
        engine.submit(limit(Side.SELL, "100.00", 2, "own", "DESK", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "100.00", 10, "other", "TAKER", SelfTradeMode.ALLOW));

        MatchResult hit = engine.submit(limit(Side.BUY, "100.00", 5, "lift", "DESK", SelfTradeMode.DECREMENT));

        assertEquals(OrderStatus.FILLED, hit.order().status());
        assertEquals(3, hit.order().executedQuantity());
        assertEquals(2, hit.order().preventedQuantity());
        assertEquals(1, hit.trades().size());
        assertEquals(3, hit.trades().get(0).quantity());
        assertEquals(2, hit.trades().get(0).restingOrderId());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertEquals(7, engine.find(2).orElseThrow().leavesQuantity());
        assertEquals(3, engine.position("DESK", "BTC-USD").orElseThrow().netQuantity());
        assertEquals(-3, engine.position("TAKER", "BTC-USD").orElseThrow().netQuantity());
        assertEquals(1, engine.position("DESK", "BTC-USD").orElseThrow().tradeCount());
    }

    @Test
    void aRemainderRestsAfterOwnQuotesAreCancelled() {
        engine.submit(limit(Side.BUY, "99.00", 2, "own", "TAKER", SelfTradeMode.ALLOW));
        MatchResult sold = engine.submit(limit(Side.SELL, "99.00", 5, "hit", "TAKER", SelfTradeMode.CANCEL_RESTING));

        assertEquals(OrderStatus.NEW, sold.order().status());
        assertEquals(5, sold.order().leavesQuantity());
        assertEquals(0, sold.trades().size());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertEquals(1, engine.depth("BTC-USD", 5).asks().size());
        assertTrue(engine.depth("BTC-USD", 5).bids().isEmpty());
        assertEquals(SelfTradeMode.CANCEL_RESTING, engine.find(sold.order().id()).orElseThrow().prevention());
    }

    @Test
    void anImmediateOrderExpiresAfterCancellingOwnQuotesWhenNothingElseCrosses() {
        engine.submit(limit(Side.SELL, "100.00", 2, "own", "DESK", SelfTradeMode.ALLOW));
        MatchResult hit = engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.IOC,
                Price.parse("100.00", 2), 2, "ioc", "DESK", SelfTradeMode.CANCEL_RESTING
        ));

        assertEquals(OrderStatus.EXPIRED, hit.order().status());
        assertEquals(0, hit.order().preventedQuantity());
        assertEquals(0, hit.trades().size());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
        assertEquals(ExecType.EXPIRED, hit.reports().get(hit.reports().size() - 1).execType());
    }

    @Test
    void aMarketOrderSkipsOwnQuotesAndTakesTheNextLevel() {
        engine.submit(limit(Side.SELL, "100.00", 1, "own", "TAKER", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "102.00", 2, "other", "DESK", SelfTradeMode.ALLOW));
        MatchResult hit = engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.MARKET, TimeInForce.IOC,
                null, 2, "mkt", "TAKER", SelfTradeMode.CANCEL_RESTING
        ));

        assertEquals(OrderStatus.FILLED, hit.order().status());
        assertEquals(Price.parse("102.00", 2), hit.trades().get(0).priceTicks());
        assertEquals(2, hit.trades().get(0).quantity());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertEquals(OrderStatus.FILLED, engine.find(2).orElseThrow().status());
    }

    @Test
    void aFillOrKillThatWouldPreventIsRejectedAndTheBookStays() {
        MatchResult rested = engine.submit(limit(Side.SELL, "100.00", 5, "own", "DESK", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "100.00", 5, "other", "TAKER", SelfTradeMode.ALLOW));
        Order before = engine.find(rested.order().id()).orElseThrow();
        BookImage beforeImage = engine.image();

        MatchResult rejected = engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.FOK,
                Price.parse("100.00", 2), 6, "fok", "DESK", SelfTradeMode.DECREMENT
        ));

        assertEquals(OrderStatus.REJECTED, rejected.order().status());
        assertEquals(RejectReason.FOK_NOT_FILLABLE, rejected.order().rejectReason());
        assertEquals(0, rejected.trades().size());
        assertEquals(before, engine.find(before.id()).orElseThrow());
        assertEquals(2, engine.depth("BTC-USD", 5).asks().get(0).orderCount());
        assertEquals(10, engine.depth("BTC-USD", 5).asks().get(0).quantity());
        assertEquals(beforeImage.depth("BTC-USD").asks(), engine.image().depth("BTC-USD").asks());
        assertEquals(beforeImage.orders().get(0), engine.image().orders().get(0));
        assertEquals(beforeImage.orders().get(1), engine.image().orders().get(1));
        assertTrue(engine.allPositions().isEmpty());
    }

    @Test
    void aFillOrKillCancelsOwnQuotesWhenTheRestOfTheBookCanFillIt() {
        engine.submit(limit(Side.SELL, "100.00", 2, "own", "DESK", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "100.00", 4, "other", "TAKER", SelfTradeMode.ALLOW));

        MatchResult filled = engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.FOK,
                Price.parse("100.00", 2), 4, "fok", "DESK", SelfTradeMode.CANCEL_RESTING
        ));

        assertEquals(OrderStatus.FILLED, filled.order().status());
        assertEquals(4, filled.trades().get(0).quantity());
        assertEquals(2, filled.trades().get(0).restingOrderId());
        assertEquals(OrderStatus.CANCELLED, engine.find(1).orElseThrow().status());
        assertTrue(engine.depth("BTC-USD", 5).asks().isEmpty());
    }

    @Test
    void aFillOrKillStopsBeforeLiquidityBehindASameAccountOrder() {
        engine.submit(limit(Side.SELL, "100.00", 1, "own", "DESK", SelfTradeMode.ALLOW));
        engine.submit(limit(Side.SELL, "100.00", 10, "behind", "TAKER", SelfTradeMode.ALLOW));
        MatchResult rejected = engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.FOK,
                Price.parse("100.00", 2), 1, "fok", "DESK", SelfTradeMode.CANCEL_AGGRESSOR
        ));
        assertEquals(RejectReason.FOK_NOT_FILLABLE, rejected.order().rejectReason());
        assertEquals(OrderStatus.NEW, engine.find(1).orElseThrow().status());
        assertEquals(OrderStatus.NEW, engine.find(2).orElseThrow().status());
        assertEquals(11, engine.depth("BTC-USD", 5).asks().get(0).quantity());
    }

    @Test
    void anOrderThatDoesNotCrossLeavesTheSameAccountAlone() {
        engine.submit(limit(Side.SELL, "101.00", 2, "above", "DESK", SelfTradeMode.ALLOW));
        MatchResult bid = engine.submit(limit(Side.BUY, "100.00", 2, "bid", "DESK", SelfTradeMode.CANCEL_BOTH));
        assertEquals(OrderStatus.NEW, bid.order().status());
        assertEquals(0, bid.trades().size());
        assertEquals(OrderStatus.NEW, engine.find(1).orElseThrow().status());
        assertEquals(1, engine.depth("BTC-USD", 5).bids().size());
        assertEquals(1, engine.depth("BTC-USD", 5).asks().size());
    }

    @Test
    void theSamePreventionCommandsReplayToTheSameBook() {
        List<NewOrder> commands = List.of(
                limit(Side.SELL, "100.00", 4, "own", "DESK", SelfTradeMode.ALLOW),
                limit(Side.SELL, "100.00", 3, "other", "TAKER", SelfTradeMode.ALLOW),
                limit(Side.BUY, "100.00", 5, "lift", "DESK", SelfTradeMode.DECREMENT),
                limit(Side.BUY, "99.00", 1, "bid", "DESK", SelfTradeMode.CANCEL_RESTING)
        );
        assertEquals(imageOf(commands), imageOf(replay(commands)));
    }

    private static BookImage imageOf(List<NewOrder> commands) {
        MatchingEngine engine = MatchingEngine.withDefaults();
        for (NewOrder command : commands) {
            engine.submit(command);
        }
        return engine.image();
    }

    private static List<NewOrder> replay(List<NewOrder> commands) {
        List<NewOrder> decoded = new ArrayList<>();
        for (NewOrder command : commands) {
            decoded.add(JournalCodec.decode(JournalCodec.encodeEnter(command)).order());
        }
        return decoded;
    }

    private static NewOrder limit(
            Side side,
            String price,
            long quantity,
            String clientOrderId,
            String accountId,
            SelfTradeMode prevention
    ) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, 2),
                quantity,
                clientOrderId,
                accountId,
                prevention
        );
    }
}
