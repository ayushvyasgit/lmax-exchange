package exchange.domain;

/** A print. The price is the resting order's price, never the aggressor's limit. */
public record Trade(
        long tradeId,
        String symbol,
        long priceTicks,
        long quantity,
        long aggressorOrderId,
        long restingOrderId,
        Side aggressorSide,
        long sequence
) {
    public Trade {
        if (tradeId <= 0 || aggressorOrderId <= 0 || restingOrderId <= 0 || sequence <= 0) {
            throw new IllegalArgumentException("trade ids and sequence must be positive");
        }
        if (aggressorOrderId == restingOrderId) {
            throw new IllegalArgumentException("an order cannot trade with itself");
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (priceTicks <= 0 || quantity <= 0) {
            throw new IllegalArgumentException("price and quantity must be positive");
        }
        if (aggressorSide == null) {
            throw new IllegalArgumentException("aggressor side is required");
        }
    }
}
