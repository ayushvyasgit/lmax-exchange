package exchange.domain;

/** Aggregated resting quantity at one price. */
public record DepthLevel(long priceTicks, long quantity, int orderCount) {
    public DepthLevel {
        if (priceTicks <= 0) {
            throw new IllegalArgumentException("price must be positive");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        if (orderCount <= 0) {
            throw new IllegalArgumentException("order count must be positive");
        }
    }
}
