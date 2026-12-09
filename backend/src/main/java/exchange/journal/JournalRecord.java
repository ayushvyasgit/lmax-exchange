package exchange.journal;

import exchange.domain.NewOrder;

import java.util.Objects;

/**
 * One append. The line and the checksum are fixed when the record is opened.
 * Sealing adds the outcome and does not change the bytes the chain covers.
 */
public record JournalRecord(
        long index,
        long ringSequence,
        int previousChain,
        int chain,
        String line,
        JournalKind kind,
        NewOrder order,
        long cancelOrderId,
        JournalOutcome outcome
) {
    public JournalRecord {
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        if (ringSequence < 0) {
            throw new IllegalArgumentException("ring sequence must be non-negative");
        }
        if (line == null || line.isBlank()) {
            throw new IllegalArgumentException("line is required");
        }
        if (kind == null) {
            throw new IllegalArgumentException("kind is required");
        }
        if (kind == JournalKind.ENTER) {
            if (order == null) {
                throw new IllegalArgumentException("enter record needs an order");
            }
            if (cancelOrderId != 0) {
                throw new IllegalArgumentException("enter record has no cancel id");
            }
        } else if (order != null || cancelOrderId <= 0) {
            throw new IllegalArgumentException("cancel record needs an order id");
        }
    }

    public boolean open() {
        return outcome == null;
    }

    public JournalRecord seal(JournalOutcome outcome) {
        if (this.outcome != null) {
            throw new IllegalStateException("journal record " + index + " is already sealed");
        }
        return withOutcome(outcome);
    }

    public JournalRecord withOutcome(JournalOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        return new JournalRecord(
                index,
                ringSequence,
                previousChain,
                chain,
                line,
                kind,
                order,
                cancelOrderId,
                outcome
        );
    }
}
