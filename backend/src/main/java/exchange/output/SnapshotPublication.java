package exchange.output;

import exchange.domain.DepthSnapshot;
import exchange.domain.ExecutionReport;
import exchange.domain.Instrument;
import exchange.domain.Order;
import exchange.domain.Trade;

import java.util.List;

/**
 * The book as one session asked to see it, copied on the business-logic thread
 * before any later command is published. {@code account} is null when the
 * session asked for every account. {@code sessionId} names the socket.
 */
public record SnapshotPublication(
        long sessionId,
        Instrument instrument,
        String account,
        int depth,
        DepthSnapshot book,
        List<Trade> trades,
        List<Order> orders,
        List<QuotedPosition> positions,
        List<ExecutionReport> reports
) {
    public SnapshotPublication {
        if (sessionId <= 0) {
            throw new IllegalArgumentException("session id must be positive");
        }
        if (instrument == null) {
            throw new IllegalArgumentException("instrument is required");
        }
        if (account != null && account.isBlank()) {
            account = null;
        }
        if (depth <= 0) {
            throw new IllegalArgumentException("depth must be positive");
        }
        if (book == null) {
            throw new IllegalArgumentException("book is required");
        }
        if (!instrument.symbol().equals(book.symbol())) {
            throw new IllegalArgumentException("book symbol does not match the instrument");
        }
        trades = List.copyOf(trades);
        orders = List.copyOf(orders);
        positions = List.copyOf(positions);
        reports = List.copyOf(reports);
    }

    public String symbol() {
        return instrument.symbol();
    }
}
