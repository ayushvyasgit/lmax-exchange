package exchange.journal;

import exchange.domain.ExecutionReport;
import exchange.domain.Trade;
import exchange.engine.MatchResult;
import exchange.engine.MatchingException;
import exchange.ingress.IngressEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What the business-logic thread observed after it tried a journaled command.
 * An applied command consumed an order id, including a business reject.
 * A fault left the book unchanged and must be reproduced as the same exception.
 */
public record JournalOutcome(
        boolean applied,
        long orderId,
        String status,
        long engineSequence,
        List<Long> tradeIds,
        String rejectReason,
        String fault,
        String faultMessage,
        String symbol
) {
    public JournalOutcome {
        tradeIds = List.copyOf(tradeIds);
        if (applied) {
            if (orderId <= 0) {
                throw new IllegalArgumentException("an applied command has an order id");
            }
            if (status == null || status.isBlank()) {
                throw new IllegalArgumentException("an applied command needs a status");
            }
            if (engineSequence <= 0) {
                throw new IllegalArgumentException("an applied command needs an engine sequence");
            }
            if (fault != null || faultMessage != null) {
                throw new IllegalArgumentException("an applied command has no fault");
            }
        } else {
            if (orderId != 0 || engineSequence != 0 || status != null || rejectReason != null || symbol != null) {
                throw new IllegalArgumentException("a failed command has no book result");
            }
            if (fault == null || fault.isBlank()) {
                throw new IllegalArgumentException("a failed command needs a fault");
            }
            if (!tradeIds.isEmpty()) {
                throw new IllegalArgumentException("a failed command has no trades");
            }
        }
        for (Long tradeId : tradeIds) {
            if (tradeId == null || tradeId <= 0) {
                throw new IllegalArgumentException("trade id must be positive");
            }
        }
    }

    public static JournalOutcome applied(
            long orderId,
            String status,
            long engineSequence,
            List<Long> tradeIds,
            String rejectReason,
            String symbol
    ) {
        return new JournalOutcome(true, orderId, status, engineSequence, tradeIds, rejectReason, null, null, symbol);
    }

    public static JournalOutcome failed(String fault, String faultMessage) {
        return new JournalOutcome(false, 0L, null, 0L, List.of(), null, fault, faultMessage, null);
    }

    public static JournalOutcome from(IngressEvent event) {
        Objects.requireNonNull(event, "event");
        RuntimeException failure = event.failure();
        if (failure != null) {
            String fault = failure instanceof MatchingException matching
                    ? matching.code().name()
                    : failure.getClass().getSimpleName();
            return failed(fault, failure.getMessage());
        }
        MatchResult match = event.matchResult();
        if (match == null) {
            return failed("ERROR", "command produced no result");
        }
        long engineSequence = match.order().sequence();
        for (ExecutionReport report : match.reports()) {
            if (report.sequence() > engineSequence) {
                engineSequence = report.sequence();
            }
        }
        List<Long> tradeIds = new ArrayList<>(match.trades().size());
        for (Trade trade : match.trades()) {
            tradeIds.add(trade.tradeId());
        }
        String reason = match.order().rejectReason() == null ? null : match.order().rejectReason().name();
        return applied(
                match.order().id(),
                match.order().status().name(),
                engineSequence,
                tradeIds,
                reason,
                match.order().symbol()
        );
    }
}
