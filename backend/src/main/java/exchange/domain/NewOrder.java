package exchange.domain;

/**
 * A request to enter an order. {@code priceTicks} is null for a market order.
 * The symbol is canonicalized by the engine. The client order id and account id
 * are optional. A blank account means the desk account. A missing prevention
 * mode allows a self-trade.
 */
public record NewOrder(
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        Long priceTicks,
        long quantity,
        String clientOrderId,
        String accountId,
        SelfTradeMode prevention
) {
    public NewOrder {
        accountId = AccountIds.canonical(accountId);
        prevention = SelfTradeMode.canonical(prevention);
    }

    public NewOrder(
            String symbol,
            Side side,
            OrderType type,
            TimeInForce timeInForce,
            Long priceTicks,
            long quantity,
            String clientOrderId,
            String accountId
    ) {
        this(symbol, side, type, timeInForce, priceTicks, quantity, clientOrderId, accountId, SelfTradeMode.ALLOW);
    }

    public NewOrder(
            String symbol,
            Side side,
            OrderType type,
            TimeInForce timeInForce,
            Long priceTicks,
            long quantity,
            String clientOrderId
    ) {
        this(symbol, side, type, timeInForce, priceTicks, quantity, clientOrderId, null, SelfTradeMode.ALLOW);
    }
}
