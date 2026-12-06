package exchange.domain;

/**
 * A request to enter an order. {@code priceTicks} is null for a market order.
 * The symbol is canonicalized by the engine; the client order id is optional.
 */
public record NewOrder(
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        Long priceTicks,
        long quantity,
        String clientOrderId
) {
}
