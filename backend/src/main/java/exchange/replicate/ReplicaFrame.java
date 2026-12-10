package exchange.replicate;

import exchange.journal.JournalRecord;

import java.util.Objects;

/**
 * One journal line handed to the replica. The line is the bytes that will be checksummed.
 * The claimed chain is what the primary says the link should be. The replica recomputes it.
 */
public record ReplicaFrame(long index, long ringSequence, int previousChain, int chain, String line) {
    public ReplicaFrame {
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        if (ringSequence < 0) {
            throw new IllegalArgumentException("ring sequence must be non-negative");
        }
        if (line == null) {
            throw new IllegalArgumentException("line is required");
        }
    }

    public static ReplicaFrame copy(JournalRecord record) {
        Objects.requireNonNull(record, "record");
        return new ReplicaFrame(
                record.index(),
                record.ringSequence(),
                record.previousChain(),
                record.chain(),
                record.line()
        );
    }
}
