package exchange.engine;

import exchange.domain.DepthSnapshot;
import exchange.domain.ExecutionReport;
import exchange.domain.Position;
import exchange.domain.Trade;

import java.util.List;

/**
 * What one command did to a book. {@code positions} keeps the last value per
 * account when a self-trade applied two legs. The depth is capped at
 * {@link MatchingEngine#MARKET_DEPTH}.
 */
public record MarketUpdate(
        String symbol,
        long sequence,
        DepthSnapshot depth,
        List<Trade> trades,
        List<ExecutionReport> reports,
        List<Position> positions
) {
    public MarketUpdate {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (depth == null) {
            throw new IllegalArgumentException("depth is required");
        }
        trades = List.copyOf(trades);
        reports = List.copyOf(reports);
        positions = List.copyOf(positions);
    }
}
