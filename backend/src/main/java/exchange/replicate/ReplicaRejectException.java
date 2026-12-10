package exchange.replicate;

import java.util.Objects;

/** The replica thread refused one frame. The log is unchanged. */
public final class ReplicaRejectException extends RuntimeException {
    private final ReplicaReject reason;

    public ReplicaRejectException(ReplicaReject reason, String detail) {
        super(text(reason, detail));
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public ReplicaReject reason() {
        return reason;
    }

    private static String text(ReplicaReject reason, String detail) {
        Objects.requireNonNull(reason, "reason");
        if (detail == null || detail.isBlank()) {
            return reason.name();
        }
        return detail;
    }
}
