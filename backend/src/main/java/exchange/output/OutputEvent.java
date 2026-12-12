package exchange.output;

import java.util.Objects;

/**
 * One preallocated slot on the output ring. The business-logic thread fills it
 * and publishes. The output processor reads it, and only then may the slot be
 * claimed again. The publication objects themselves are immutable, so a handler
 * may keep those and must not keep this slot.
 */
public final class OutputEvent {
    public enum Kind {
        NONE,
        MARKET,
        SNAPSHOT,
        UNSUBSCRIBE,
        FAULT
    }

    private Kind kind = Kind.NONE;
    private long sequence = -1L;
    private MarketPublication market;
    private SnapshotPublication snapshot;
    private long sessionId;
    private String fault;

    public void prepare(long sequence) {
        this.sequence = sequence;
        this.kind = Kind.NONE;
        this.market = null;
        this.snapshot = null;
        this.sessionId = 0L;
        this.fault = null;
    }

    public void market(MarketPublication publication) {
        this.kind = Kind.MARKET;
        this.market = Objects.requireNonNull(publication, "publication");
        this.snapshot = null;
        this.sessionId = 0L;
        this.fault = null;
    }

    public void snapshot(SnapshotPublication publication) {
        this.kind = Kind.SNAPSHOT;
        this.snapshot = Objects.requireNonNull(publication, "publication");
        this.market = null;
        this.sessionId = publication.sessionId();
        this.fault = null;
    }

    public void unsubscribe(long sessionId) {
        if (sessionId <= 0) {
            throw new IllegalArgumentException("session id must be positive");
        }
        this.kind = Kind.UNSUBSCRIBE;
        this.sessionId = sessionId;
        this.market = null;
        this.snapshot = null;
        this.fault = null;
    }

    public void fault(String message) {
        this.kind = Kind.FAULT;
        this.fault = message == null || message.isBlank() ? "output publish failed" : message;
        this.market = null;
        this.snapshot = null;
        this.sessionId = 0L;
    }

    /** Drop the publication so a reused slot does not keep the previous book. */
    public void release() {
        this.market = null;
        this.snapshot = null;
        this.fault = null;
    }

    public Kind kind() {
        return kind;
    }

    public long sequence() {
        return sequence;
    }

    public MarketPublication market() {
        return market;
    }

    public SnapshotPublication snapshot() {
        return snapshot;
    }

    public long sessionId() {
        return sessionId;
    }

    public String fault() {
        return fault;
    }
}
