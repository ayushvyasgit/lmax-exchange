package exchange.output;

import exchange.domain.DepthSnapshot;
import exchange.domain.ExecutionReport;
import exchange.domain.Instrument;
import exchange.domain.Trade;

import java.util.List;

/**
 * One command's effect on the book, copied on the business-logic thread.
 * The lists are immutable, so the marshaller can read them after the next command.
 */
public record MarketPublication(
        Instrument instrument,
        long sequence,
        DepthSnapshot depth,
        List<Trade> trades,
        List<ExecutionReport> reports,
        List<QuotedPosition> positions
) {
    public MarketPublication {
        if (instrument == null) {
            throw new IllegalArgumentException("instrument is required");
        }
        if (sequence < 0) {
            throw new IllegalArgumentException("sequence must not be negative");
        }
        if (depth == null) {
            throw new IllegalArgumentException("depth is required");
        }
        if (!instrument.symbol().equals(depth.symbol())) {
            throw new IllegalArgumentException("depth symbol does not match the instrument");
        }
        trades = List.copyOf(trades);
        reports = List.copyOf(reports);
        positions = List.copyOf(positions);
    }

    public String symbol() {
        return instrument.symbol();
    }
}
