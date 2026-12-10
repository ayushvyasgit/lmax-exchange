package exchange.replicate;

import java.util.Objects;

/** The business-logic thread could not get the replica to confirm a journal line. */
public final class ReplicationException extends RuntimeException {
    private final ReplicaReject reason;
    private final long index;

    public ReplicationException(ReplicaReject reason, long index, String detail) {
        super(text(reason, index, detail));
        this.reason = Objects.requireNonNull(reason, "reason");
        this.index = index;
    }

    public ReplicaReject reason() {
        return reason;
    }

    public long index() {
        return index;
    }

    private static String text(ReplicaReject reason, long index, String detail) {
        Objects.requireNonNull(reason, "reason");
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        String base = "replica rejected index " + index + " (" + reason + ")";
        if (detail == null || detail.isBlank()) {
            return base;
        }
        return base + ": " + detail;
    }
}
