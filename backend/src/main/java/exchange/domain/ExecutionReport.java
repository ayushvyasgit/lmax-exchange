package exchange.domain;

/**
 * One lifecycle event for an order: acceptance, a fill, a cancel, an expiry, a reject,
 * or quantity removed by self-trade prevention.
 * {@code sequence} is the engine sequence of this event, which can be later than the order's accept sequence.
 * {@code preventedQuantity} is the total removed from the order so far, not just this event.
 */
public record ExecutionReport(
        long orderId,
        String clientOrderId,
        String symbol,
        ExecType execType,
        OrderStatus orderStatus,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        Long orderPriceTicks,
        long orderQuantity,
        long lastQuantity,
        Long lastPriceTicks,
        long cumulativeQuantity,
        long leavesQuantity,
        Long tradeId,
        RejectReason rejectReason,
        String text,
        long sequence,
        String accountId,
        SelfTradeMode prevention,
        long preventedQuantity
) {
    public ExecutionReport {
        if (orderId <= 0 || sequence <= 0) {
            throw new IllegalArgumentException("order id and sequence must be positive");
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (execType == null || orderStatus == null || side == null || type == null || timeInForce == null) {
            throw new IllegalArgumentException("execution report is missing an enum");
        }
        if (orderQuantity <= 0 || lastQuantity < 0 || cumulativeQuantity < 0 || leavesQuantity < 0) {
            throw new IllegalArgumentException("quantities must not be negative");
        }
        if (lastQuantity == 0 && lastPriceTicks != null) {
            throw new IllegalArgumentException("a last price requires a last quantity");
        }
        if (execType == ExecType.TRADE && (lastQuantity <= 0 || lastPriceTicks == null || tradeId == null)) {
            throw new IllegalArgumentException("a trade report needs a price, a quantity, and a trade id");
        }
        if (execType == ExecType.PREVENTED && lastQuantity <= 0) {
            throw new IllegalArgumentException("a prevention report needs the quantity removed");
        }
        if (preventedQuantity < 0) {
            throw new IllegalArgumentException("prevented quantity must not be negative");
        }
        prevention = SelfTradeMode.canonical(prevention);
        accountId = AccountIds.canonical(accountId);
        if (accountId == null) {
            throw new IllegalArgumentException("account id is required");
        }
    }

    public static ExecutionReport of(
            Order order,
            ExecType execType,
            long lastQuantity,
            Long lastPriceTicks,
            Long tradeId,
            String text,
            long sequence
    ) {
        return new ExecutionReport(
                order.id(),
                order.clientOrderId(),
                order.symbol(),
                execType,
                order.status(),
                order.side(),
                order.type(),
                order.timeInForce(),
                order.priceTicks(),
                order.quantity(),
                lastQuantity,
                lastPriceTicks,
                order.executedQuantity(),
                order.leavesQuantity(),
                tradeId,
                order.rejectReason(),
                text,
                sequence,
                order.accountId(),
                order.prevention(),
                order.preventedQuantity()
        );
    }
}
