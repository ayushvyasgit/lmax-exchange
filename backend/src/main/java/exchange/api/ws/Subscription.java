package exchange.api.ws;

/** What one socket wants to hear. {@code account} is null when the socket asked for every account. */
public record Subscription(String symbol, String account, int depth) {
    public Subscription {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (depth <= 0) {
            throw new IllegalArgumentException("depth must be positive");
        }
    }
}
