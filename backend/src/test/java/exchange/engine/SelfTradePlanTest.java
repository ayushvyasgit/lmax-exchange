package exchange.engine;

import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SelfTradePlanTest {
    @Test
    void allowPrintsASameAccountCrossAndThenTheNextOrder() {
        Order aggressor = aggressor("DESK", 5, SelfTradeMode.ALLOW);
        SelfTradePlan plan = SelfTradePlan.plan(List.of(resting(1, "DESK", 2), resting(2, "TAKER", 4)), aggressor);
        assertEquals(5, plan.filled());
        assertFalse(plan.aggressorStopped());
        assertEquals(List.of(
                new SelfTradePlan.Step(SelfTradePlan.Action.TRADE, 1, 2),
                new SelfTradePlan.Step(SelfTradePlan.Action.TRADE, 2, 3)
        ), plan.steps());
    }

    @Test
    void cancelRestingRemovesSameAccountOrdersAndStillFillsTheRest() {
        Order aggressor = aggressor("DESK", 2, SelfTradeMode.CANCEL_RESTING);
        SelfTradePlan plan = SelfTradePlan.plan(List.of(
                resting(1, "DESK", 3),
                resting(2, "DESK", 1),
                resting(3, "TAKER", 2),
                resting(4, "TAKER", 9)
        ), aggressor);
        assertEquals(2, plan.filled());
        assertFalse(plan.aggressorStopped());
        assertEquals(List.of(
                new SelfTradePlan.Step(SelfTradePlan.Action.CANCEL_RESTING, 1, 3),
                new SelfTradePlan.Step(SelfTradePlan.Action.CANCEL_RESTING, 2, 1),
                new SelfTradePlan.Step(SelfTradePlan.Action.TRADE, 3, 2)
        ), plan.steps());
    }

    @Test
    void cancelAggressorStopsBeforeLiquidityBehindTheSameAccount() {
        Order aggressor = aggressor("TAKER", 6, SelfTradeMode.CANCEL_AGGRESSOR);
        SelfTradePlan plan = SelfTradePlan.plan(List.of(
                resting(1, "DESK", 2),
                resting(2, "TAKER", 1),
                resting(3, "DESK", 10)
        ), aggressor);
        assertEquals(2, plan.filled());
        assertTrue(plan.aggressorStopped());
        assertEquals(List.of(
                new SelfTradePlan.Step(SelfTradePlan.Action.TRADE, 1, 2),
                new SelfTradePlan.Step(SelfTradePlan.Action.STOP, 2, 4)
        ), plan.steps());
    }

    @Test
    void cancelBothCancelsTheRestingOrderAndStopsWithNoFill() {
        Order aggressor = aggressor("DESK", 3, SelfTradeMode.CANCEL_BOTH);
        SelfTradePlan plan = SelfTradePlan.plan(List.of(resting(8, "DESK", 5), resting(9, "TAKER", 5)), aggressor);
        assertEquals(0, plan.filled());
        assertTrue(plan.aggressorStopped());
        assertEquals(List.of(
                new SelfTradePlan.Step(SelfTradePlan.Action.CANCEL_RESTING, 8, 5),
                new SelfTradePlan.Step(SelfTradePlan.Action.STOP, 8, 3)
        ), plan.steps());
    }

    @Test
    void decrementConsumesTheOverlapAndCanStillTradeWhatRemains() {
        Order aggressor = aggressor("DESK", 5, SelfTradeMode.DECREMENT);
        SelfTradePlan plan = SelfTradePlan.plan(List.of(
                resting(1, "DESK", 2),
                resting(2, "DESK", 2),
                resting(3, "TAKER", 10)
        ), aggressor);
        assertEquals(1, plan.filled());
        assertFalse(plan.aggressorStopped());
        assertEquals(List.of(
                new SelfTradePlan.Step(SelfTradePlan.Action.DECREMENT, 1, 2),
                new SelfTradePlan.Step(SelfTradePlan.Action.DECREMENT, 2, 2),
                new SelfTradePlan.Step(SelfTradePlan.Action.TRADE, 3, 1)
        ), plan.steps());
    }

    @Test
    void decrementStopsWhenTheAggressorIsExhausted() {
        Order aggressor = aggressor("DESK", 4, SelfTradeMode.DECREMENT);
        SelfTradePlan plan = SelfTradePlan.plan(List.of(resting(1, "DESK", 10), resting(2, "TAKER", 10)), aggressor);
        assertEquals(0, plan.filled());
        assertEquals(List.of(new SelfTradePlan.Step(SelfTradePlan.Action.DECREMENT, 1, 4)), plan.steps());
    }

    @Test
    void anEmptyBookFillsNothing() {
        SelfTradePlan plan = SelfTradePlan.plan(List.of(), aggressor("DESK", 1, SelfTradeMode.CANCEL_RESTING));
        assertEquals(0, plan.filled());
        assertTrue(plan.steps().isEmpty());
        assertFalse(plan.aggressorStopped());
    }

    @Test
    void aPlanRejectsAnOrderThatIsNotOpen() {
        Order closed = new Order(
                1, null, "BTC-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC,
                100L, 1, 1, OrderStatus.FILLED, null, 1, "DESK"
        );
        assertThrows(IllegalArgumentException.class, () -> SelfTradePlan.plan(List.of(closed), aggressor("DESK", 1, SelfTradeMode.ALLOW)));
        assertThrows(IllegalArgumentException.class, () -> SelfTradePlan.plan(null, aggressor("DESK", 1, SelfTradeMode.ALLOW)));
        assertThrows(IllegalArgumentException.class, () -> new SelfTradePlan.Step(null, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new SelfTradePlan.Step(SelfTradePlan.Action.TRADE, 0, 1));
    }

    private static Order resting(long id, String account, long quantity) {
        return new Order(
                id, null, "BTC-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC,
                100L, quantity, 0, OrderStatus.NEW, null, 1, account
        );
    }

    private static Order aggressor(String account, long quantity, SelfTradeMode mode) {
        return new Order(
                50, null, "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                100L, quantity, 0, OrderStatus.NEW, null, 2, account, mode, 0
        );
    }
}
