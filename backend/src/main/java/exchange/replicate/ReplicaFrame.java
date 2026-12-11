package exchange.replicate;

import exchange.journal.JournalRecord;

import java.util.Objects;

/**
 * One journal line handed to the replica. The line is the bytes that will be checksummed.
 * The claimed chain is what the primary says the link should be. The replica recomputes it.
 * A release frame asks the replica to forget {@code index}, which must be its cursor.
 */
public record ReplicaFrame(
        long index,
        long ringSequence,
        int previousChain,
        int chain,
        String line,
        boolean release
) {
    public ReplicaFrame(long index, long ringSequence, int previousChain, int chain, String line) {
        this(index, ringSequence, previousChain, chain, line, false);
    }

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

    /** Asks the replica thread to drop a confirmed index. The line is not checksummed. */
    public static ReplicaFrame release(long index) {
        return new ReplicaFrame(index, 0L, 0, 0, "-", true);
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
