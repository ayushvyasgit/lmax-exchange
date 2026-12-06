package exchange.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderTest {
    @Test
    void partialThenFullFillMovesThroughTheWorkingStatuses() {
        Order order = working(10);

        Order partial = order.fill(4);
        assertEquals(4, partial.executedQuantity());
        assertEquals(6, partial.leavesQuantity());
        assertEquals(OrderStatus.PARTIALLY_FILLED, partial.status());
        assertTrue(partial.isWorking());

        Order filled = partial.fill(6);
        assertEquals(10, filled.executedQuantity());
        assertEquals(0, filled.leavesQuantity());
        assertEquals(OrderStatus.FILLED, filled.status());
        assertFalse(filled.isWorking());
        assertEquals(order.id(), filled.id());
        assertEquals(order.sequence(), filled.sequence());
    }

    @Test
    void cancelAndExpireKeepTheExecutedQuantity() {
        Order partial = working(10).fill(3);

        Order cancelled = partial.cancelRemaining();
        assertEquals(OrderStatus.CANCELLED, cancelled.status());
        assertEquals(3, cancelled.executedQuantity());
        assertEquals(7, cancelled.leavesQuantity());
        assertFalse(cancelled.isWorking());

        Order expired = partial.expireRemaining();
        assertEquals(OrderStatus.EXPIRED, expired.status());
        assertEquals(3, expired.executedQuantity());
    }

    @Test
    void rejectClearsAnyChanceOfResting() {
        Order rejected = working(5).reject(RejectReason.FOK_NOT_FILLABLE);

        assertEquals(OrderStatus.REJECTED, rejected.status());
        assertEquals(RejectReason.FOK_NOT_FILLABLE, rejected.rejectReason());
        assertEquals(0, rejected.executedQuantity());
        assertFalse(rejected.isWorking());
    }

    @Test
    void refusesFillsAndCancelsOnATerminalOrder() {
        Order filled = working(2).fill(2);
        assertThrows(IllegalStateException.class, () -> filled.fill(1));
        assertThrows(IllegalStateException.class, filled::cancelRemaining);
        assertThrows(IllegalStateException.class, filled::expireRemaining);
        assertThrows(IllegalArgumentException.class, () -> working(2).fill(0));
        assertThrows(IllegalArgumentException.class, () -> working(2).fill(3));
        assertThrows(IllegalStateException.class, () -> working(2).fill(1).reject(RejectReason.NO_LIQUIDITY));
    }

    @Test
    void constructorRejectsImpossibleCombinations() {
        assertThrows(IllegalArgumentException.class, () -> working(0));
        assertThrows(IllegalArgumentException.class, () -> new Order(
                1, null, "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                100L, 5, 5, OrderStatus.NEW, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new Order(
                1, null, "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                100L, 5, 0, OrderStatus.REJECTED, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new Order(
                1, "  ", "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                100L, 5, 5, OrderStatus.FILLED, RejectReason.NO_LIQUIDITY, 1));
    }

    @Test
    void blankClientOrderIdIsStoredAsAbsent() {
        Order order = new Order(
                1, "   ", " btc-usd ", Side.SELL, OrderType.LIMIT, TimeInForce.GTC,
                100L, 1, 0, OrderStatus.NEW, null, 7);
        assertNull(order.clientOrderId());
        assertEquals("btc-usd", order.symbol());
    }

    @Test
    void executionReportCarriesTheOrderAfterTheEvent() {
        Order filled = working(4).fill(4);
        ExecutionReport report = ExecutionReport.of(filled, ExecType.TRADE, 4, 100L, 9L, null, 11);

        assertEquals(filled.id(), report.orderId());
        assertEquals(OrderStatus.FILLED, report.orderStatus());
        assertEquals(4, report.cumulativeQuantity());
        assertEquals(0, report.leavesQuantity());
        assertEquals(100L, report.lastPriceTicks());
        assertEquals(9L, report.tradeId());
        assertEquals(11, report.sequence());
    }

    @Test
    void tradeReportRequiresAPrintAndATradeCannotBeWithItself() {
        Order order = working(1);
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionReport.of(order, ExecType.TRADE, 0, null, null, null, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new Trade(1, "BTC-USD", 100, 1, 5, 5, Side.BUY, 1));
    }

    @Test
    void depthSnapshotDoesNotShareItsListsWithTheCaller() {
        List<DepthLevel> bids = new ArrayList<>();
        bids.add(new DepthLevel(100, 2, 1));
        DepthSnapshot snapshot = new DepthSnapshot("BTC-USD", 3, bids, List.of());
        bids.clear();

        assertEquals(1, snapshot.bids().size());
        assertEquals(0, snapshot.asks().size());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.bids().add(new DepthLevel(90, 1, 1)));
    }

    private static Order working(long quantity) {
        return new Order(
                1,
                "desk-1",
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                100L,
                quantity,
                0,
                OrderStatus.NEW,
                null,
                1
        );
    }
}
