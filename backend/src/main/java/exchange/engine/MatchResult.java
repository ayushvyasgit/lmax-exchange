package exchange.engine;

import exchange.domain.ExecutionReport;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.Trade;

import java.util.List;
import java.util.Objects;

/** The aggressor (or the cancelled order) plus the prints and reports produced by the command. */
public record MatchResult(Order order, List<Trade> trades, List<ExecutionReport> reports) {
    public MatchResult {
        Objects.requireNonNull(order, "order");
        trades = List.copyOf(trades);
        reports = List.copyOf(reports);
    }

    public boolean rejected() {
        return order.status() == OrderStatus.REJECTED;
    }
}
