package exchange.engine;

import exchange.domain.AccountIds;
import exchange.domain.ExecType;
import exchange.domain.NewOrder;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Position;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingEnginePositionsTest {
    private final MatchingEngine engine = MatchingEngine.withDefaults();

    @Test
    void aBlankAccountIsTheDeskAndANamedAccountIsKeptOnTheOrder() {
        MatchResult rested = engine.submit(order(Side.SELL, "100.00", 4, "maker", null));
        assertEquals(AccountIds.DESK, rested.order().accountId());
        assertEquals(AccountIds.DESK, rested.reports().get(0).accountId());

        MatchResult taken = engine.submit(order(Side.BUY, "100.00", 4, "taker", "taker"));
        assertEquals(AccountIds.TAKER, taken.order().accountId());
        assertEquals(AccountIds.DESK, engine.find(rested.order().id()).orElseThrow().accountId());

        Position taker = engine.position("TAKER", "BTC-USD").orElseThrow();
        Position desk = engine.position("DESK", "BTC-USD").orElseThrow();
        assertEquals(4, taker.netQuantity());
        assertEquals(Price.parse("100.00", 2) * 4, taker.openCostTicks());
        assertEquals(0, taker.realizedPnlTicks());
        assertEquals(-4, desk.netQuantity());
        assertEquals(0, desk.realizedPnlTicks());
        assertEquals(List.of(desk), engine.positions("desk"));
        assertTrue(engine.positions("TAKER").stream().noneMatch(position -> position.symbol().equals("ETH-USD")));
    }

    @Test
    void aSelfTradeNetsFlatAndPublishesOnePosition() {
        List<MarketUpdate> updates = new ArrayList<>();
        engine.setMarketListener((ignored, update) -> updates.add(update));

        engine.submit(order(Side.SELL, "100.50", 3, "rest", "DESK"));
        updates.clear();
        MatchResult hit = engine.submit(order(Side.BUY, "101.00", 3, "lift", "DESK"));

        Position flat = engine.position("DESK", "BTC-USD").orElseThrow();
        assertTrue(flat.isFlat());
        assertEquals(0, flat.realizedPnlTicks());
        assertEquals(2, flat.tradeCount());
        assertEquals(1, updates.size());
        assertEquals(List.of(flat), updates.get(0).positions());
        assertEquals(1, updates.get(0).trades().size());
        assertEquals(3, updates.get(0).reports().size());
        assertEquals(hit.order().id(), updates.get(0).reports().get(1).orderId());
        assertTrue(updates.get(0).depth().bids().isEmpty());
        assertTrue(updates.get(0).depth().asks().isEmpty());
    }

    @Test
    void anExistingLongKeepsTheAggressorLegFirstWhenTheAccountTradesWithItself() {
        engine.submit(order(Side.SELL, "103.00", 1, "offer", "DESK"));
        engine.submit(order(Side.BUY, "103.00", 1, "open", "TAKER"));
        engine.submit(order(Side.SELL, "100.00", 1, "rest", "TAKER"));
        engine.submit(order(Side.BUY, "100.00", 1, "lift", "TAKER"));

        Position position = engine.position("TAKER", "BTC-USD").orElseThrow();
        assertEquals(1, position.netQuantity());
        assertEquals(10_150, position.openCostTicks());
        assertEquals(-150, position.realizedPnlTicks());
    }

    @Test
    void closingAShortRealizesPnlAndACancelDoesNot() {
        engine.submit(order(Side.BUY, "100.00", 2, "bid", "DESK"));
        engine.submit(order(Side.SELL, "100.00", 2, "short", "TAKER"));
        engine.submit(order(Side.SELL, "101.00", 2, "offer", "DESK"));
        long working = engine.submit(order(Side.BUY, "99.00", 1, "live", "DESK")).order().id();
        engine.submit(order(Side.BUY, "101.00", 2, "cover", "TAKER"));

        Position taker = engine.position("TAKER", "BTC-USD").orElseThrow();
        assertTrue(taker.isFlat());
        assertEquals(-200, taker.realizedPnlTicks());

        engine.cancel(working);
        assertEquals(taker, engine.position("TAKER", "BTC-USD").orElseThrow());
        assertEquals(ExecType.CANCELLED, engine.reports("BTC-USD", "DESK", 1).get(0).execType());
        assertEquals(OrderStatus.CANCELLED, engine.find(working).orElseThrow().status());
    }

    @Test
    void ordersAndReportsFilterByAccountAndStayNewestFirst() {
        engine.submit(order(Side.BUY, "99.00", 1, "d1", "DESK"));
        engine.submit(order(Side.BUY, "98.00", 1, "t1", "TAKER"));
        engine.submit(order(Side.SELL, "99.00", 1, "t2", "TAKER"));

        assertEquals(List.of(1L), engine.orders("BTC-USD", false, "DESK").stream().map(order -> order.id()).toList());
        assertEquals(List.of(2L, 3L), engine.orders("BTC-USD", false, "taker").stream().map(order -> order.id()).toList());
        assertEquals(3, engine.orders("BTC-USD", false).size());

        List<Long> takerSequences = engine.reports("BTC-USD", "TAKER", 10).stream()
                .map(report -> report.sequence())
                .toList();
        assertEquals(takerSequences.stream().sorted(java.util.Comparator.reverseOrder()).toList(), takerSequences);
        assertTrue(engine.reports("BTC-USD", "TAKER", 10).stream()
                .allMatch(report -> report.accountId().equals("TAKER")));
        assertTrue(engine.reports("BTC-USD", "DESK", 10).size() < engine.reports("BTC-USD", null, 10).size());
    }

    @Test
    void unknownAndMalformedAccountsConsumeNoOrderId() {
        MatchingException unknown = assertThrows(MatchingException.class, () -> engine.submit(
                order(Side.BUY, "100.00", 1, "nope", "PROP")));
        assertEquals(MatchingException.Code.UNKNOWN_ACCOUNT, unknown.code());
        assertThrows(IllegalArgumentException.class, () -> engine.submit(
                order(Side.BUY, "100.00", 1, "bad", "desk book")));
        assertThrows(MatchingException.class, () -> engine.positions("PROP"));
        assertTrue(engine.positions("DESK").isEmpty());
        assertTrue(engine.find(1).isEmpty());

        MatchResult rejected = engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.FOK, Price.parse("100.00", 2), 1, "fok", "TAKER"));
        assertEquals(1L, rejected.order().id());
        assertEquals(OrderStatus.REJECTED, rejected.order().status());
        assertTrue(engine.position("TAKER", "BTC-USD").isEmpty());
        assertEquals(ExecType.REJECTED, engine.reports("BTC-USD", "TAKER", 1).get(0).execType());
    }

    @Test
    void theSameCommandsProduceTheSamePositions() {
        assertEquals(script(MatchingEngine.withDefaults()), script(MatchingEngine.withDefaults()));
    }

    private static List<Position> script(MatchingEngine engine) {
        engine.submit(order(Side.SELL, "101.00", 4, "s", "DESK"));
        engine.submit(order(Side.BUY, "101.00", 3, "b", "TAKER"));
        engine.submit(order(Side.SELL, "100.00", 1, "flat", "TAKER"));
        engine.cancel(1);
        return engine.allPositions();
    }

    private static NewOrder order(Side side, String price, long quantity, String clientOrderId, String accountId) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, 2),
                quantity,
                clientOrderId,
                accountId
        );
    }
}
