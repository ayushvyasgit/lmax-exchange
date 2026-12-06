package exchange.domain;

/**
 * A tradable instrument. Prices are integer ticks of {@code 10^-priceScale}.
 * {@code tickSize} and {@code lotSize} are expressed in those ticks and in whole lots.
 */
public record Instrument(
        String symbol,
        String description,
        int priceScale,
        long tickSize,
        long lotSize
) {
    public Instrument {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("description is required");
        }
        if (priceScale < 0 || priceScale > 8) {
            throw new IllegalArgumentException("priceScale must be between 0 and 8");
        }
        if (tickSize <= 0) {
            throw new IllegalArgumentException("tickSize must be positive");
        }
        if (lotSize <= 0) {
            throw new IllegalArgumentException("lotSize must be positive");
        }
        symbol = symbol.trim().toUpperCase();
        description = description.trim();
    }
}
