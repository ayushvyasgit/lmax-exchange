package exchange.domain;

import java.util.List;

/**
 * Top of book, best price first on each side. Bids are descending, asks ascending.
 * {@code sequence} is the last engine event applied to this book, or zero when nothing has happened.
 */
public record DepthSnapshot(String symbol, long sequence, List<DepthLevel> bids, List<DepthLevel> asks) {
    public DepthSnapshot {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (sequence < 0) {
            throw new IllegalArgumentException("sequence must not be negative");
        }
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
