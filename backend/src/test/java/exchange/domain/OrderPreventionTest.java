package exchange.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderPreventionTest {
    @Test
    void aPartialPreventionStaysWorkingAndAFullPreventionCancels() {
        Order order = working(10, SelfTradeMode.DECREMENT);
        Order reduced = order.prevent(4);
        assertEquals(OrderStatus.NEW, reduced.status());
        assertEquals(4, reduced.preventedQuantity());
        assertEquals(0, reduced.executedQuantity());
        assertEquals(6, reduced.leavesQuantity());
        assertEquals(SelfTradeMode.DECREMENT, reduced.prevention());
        assertTrue(reduced.isWorking());

        Order cancelled = reduced.prevent(6);
        assertEquals(OrderStatus.CANCELLED, cancelled.status());
        assertEquals(10, cancelled.preventedQuantity());
        assertEquals(0, cancelled.leavesQuantity());
        assertFalse(cancelled.isWorking());
        assertEquals(order.id(), cancelled.id());
        assertEquals(order.sequence(), cancelled.sequence());
    }

    @Test
    void aFillAfterAPreventionCanCompleteTheOpenQuantity() {
        Order order = working(10, SelfTradeMode.CANCEL_RESTING).prevent(3);
        Order partial = order.fill(4);
        assertEquals(OrderStatus.PARTIALLY_FILLED, partial.status());
        assertEquals(4, partial.executedQuantity());
        assertEquals(3, partial.preventedQuantity());
        assertEquals(3, partial.leavesQuantity());

        Order filled = partial.fill(3);
        assertEquals(OrderStatus.FILLED, filled.status());
        assertEquals(7, filled.executedQuantity());
        assertEquals(3, filled.preventedQuantity());
        assertEquals(0, filled.leavesQuantity());
        assertEquals(SelfTradeMode.CANCEL_RESTING, filled.prevention());
    }

    @Test
    void aPreventionOnAPartialFillCancelsTheRestWithoutCallingItAFill() {
        Order filled = working(8, SelfTradeMode.CANCEL_BOTH).fill(3);
        Order stopped = filled.prevent(5);
        assertEquals(OrderStatus.CANCELLED, stopped.status());
        assertEquals(3, stopped.executedQuantity());
        assertEquals(5, stopped.preventedQuantity());
        assertEquals(0, stopped.leavesQuantity());
    }

    @Test
    void cancelAndExpireKeepTheQuantityAlreadyPrevented() {
        Order order = working(9, SelfTradeMode.CANCEL_AGGRESSOR).prevent(2);
        Order cancelled = order.cancelRemaining();
        assertEquals(OrderStatus.CANCELLED, cancelled.status());
        assertEquals(2, cancelled.preventedQuantity());
        assertEquals(7, cancelled.leavesQuantity());

        Order expired = order.expireRemaining();
        assertEquals(OrderStatus.EXPIRED, expired.status());
        assertEquals(2, expired.preventedQuantity());
        assertEquals(7, expired.leavesQuantity());
    }

    @Test
    void aRejectedOrderDropsAPreventionThatHasNotBeenApplied() {
        Order rejected = working(4, SelfTradeMode.DECREMENT).reject(RejectReason.NO_LIQUIDITY);
        assertEquals(OrderStatus.REJECTED, rejected.status());
        assertEquals(0, rejected.preventedQuantity());
        assertEquals(4, rejected.leavesQuantity());
        assertEquals(SelfTradeMode.DECREMENT, rejected.prevention());
        assertEquals(RejectReason.NO_LIQUIDITY, rejected.rejectReason());
    }

    @Test
    void preventionRejectsAQuantityOutsideTheOpenAmount() {
        Order order = working(5, SelfTradeMode.DECREMENT).prevent(2);
        assertThrows(IllegalArgumentException.class, () -> order.prevent(0));
        assertThrows(IllegalArgumentException.class, () -> order.prevent(4));
        assertThrows(IllegalStateException.class, () -> order.prevent(3).prevent(1));
        assertThrows(IllegalStateException.class, () -> order.fill(3).prevent(1).prevent(1));
        assertThrows(IllegalArgumentException.class, () -> order.fill(4));
    }

    @Test
    void anOrderCannotCarryMorePreventionThanItsQuantity() {
        assertThrows(IllegalArgumentException.class, () -> new Order(
                1, null, "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                100L, 4, 2, OrderStatus.PARTIALLY_FILLED, null, 1, "DESK", SelfTradeMode.DECREMENT, 3
        ));
        assertThrows(IllegalArgumentException.class, () -> new Order(
                1, null, "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                100L, 4, 0, OrderStatus.NEW, null, 1, "DESK", SelfTradeMode.ALLOW, 4
        ));
        assertThrows(IllegalArgumentException.class, () -> new Order(
                1, null, "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                100L, 4, 1, OrderStatus.REJECTED, RejectReason.INVALID_ORDER, 1, "DESK", null, 1
        ));
    }

    @Test
    void aPreventionReportNeedsTheQuantityRemoved() {
        Order order = working(6, SelfTradeMode.CANCEL_RESTING).prevent(2);
        ExecutionReport report = ExecutionReport.of(order, ExecType.PREVENTED, 2, null, null, "self-trade prevented", 8);
        assertEquals(ExecType.PREVENTED, report.execType());
        assertEquals(2, report.lastQuantity());
        assertEquals(2, report.preventedQuantity());
        assertEquals(4, report.leavesQuantity());
        assertEquals(SelfTradeMode.CANCEL_RESTING, report.prevention());
        assertEquals("DESK", report.accountId());

        assertThrows(IllegalArgumentException.class, () -> ExecutionReport.of(
                working(6, SelfTradeMode.ALLOW), ExecType.PREVENTED, 0, null, null, "empty", 2
        ));
    }

    @Test
    void anOmittedModeOnAStoredOrderAllowsTheTrade() {
        Order order = new Order(
                3, "  ", " BTC-USD ", Side.SELL, OrderType.LIMIT, TimeInForce.GTC,
                50L, 1, 0, OrderStatus.NEW, null, 4, "taker"
        );
        assertEquals(SelfTradeMode.ALLOW, order.prevention());
        assertEquals(0, order.preventedQuantity());
        assertEquals("BTC-USD", order.symbol());
        assertEquals("TAKER", order.accountId());
        assertEquals(null, order.clientOrderId());
    }

    private static Order working(long quantity, SelfTradeMode mode) {
        return new Order(
                11,
                "rest",
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                6_500_000L,
                quantity,
                0,
                OrderStatus.NEW,
                null,
                2,
                "DESK",
                mode,
                0
        );
    }
}
