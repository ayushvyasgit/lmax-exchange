package exchange.journal;

import exchange.domain.NewOrder;
import exchange.ingress.IngressEvent;

import java.util.List;
import java.util.Objects;

/**
 * Append-only command log for one process. The business-logic thread is the only writer.
 * {@link #append} stores the canonical line before the match runs. {@link #seal} writes the
 * outcome into a new record and leaves the line alone. Readers take {@link #snapshot()}, which
 * is published with a volatile write and does not enter the input ring.
 */
public final class Journal {
    public static final int DEFAULT_CAPACITY = 4_096;

    private final int capacity;
    private final JournalRecord[] retained;
    private long appended;
    private int chain = JournalChain.GENESIS;
    private JournalRecord pending;
    private volatile Snapshot snapshot;

    public Journal() {
        this(DEFAULT_CAPACITY);
    }

    public Journal(int capacity) {
        if (capacity < 1 || capacity > 1_048_576) {
            throw new IllegalArgumentException("journal capacity must be between 1 and 1048576");
        }
        this.capacity = capacity;
        this.retained = new JournalRecord[capacity];
        this.snapshot = Snapshot.empty(capacity);
    }

    public void append(IngressEvent event, long ringSequence) {
        Objects.requireNonNull(event, "event");
        if (ringSequence < 0) {
            throw new IllegalArgumentException("ring sequence must be non-negative");
        }
        if (event.kind() != IngressEvent.Kind.ENTER && event.kind() != IngressEvent.Kind.CANCEL) {
            return;
        }
        if (pending != null) {
            throw new IllegalStateException("journal record " + pending.index() + " is still open");
        }
        long index = appended + 1;
        String line;
        JournalKind kind;
        NewOrder order = null;
        long cancelOrderId = 0L;
        if (event.kind() == IngressEvent.Kind.ENTER) {
            kind = JournalKind.ENTER;
            order = Objects.requireNonNull(event.order(), "order");
            line = JournalCodec.encodeEnter(order);
        } else {
            kind = JournalKind.CANCEL;
            cancelOrderId = event.orderId();
            line = JournalCodec.encodeCancel(cancelOrderId);
        }
        int next = JournalChain.link(chain, line);
        JournalRecord record = new JournalRecord(
                index,
                ringSequence,
                chain,
                next,
                line,
                kind,
                order,
                cancelOrderId,
                null
        );
        retained[slot(index)] = record;
        chain = next;
        appended = index;
        pending = record;
        publish();
    }

    public void seal(JournalOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        if (pending == null) {
            throw new IllegalStateException("no journal record is open");
        }
        JournalRecord sealed = pending.seal(outcome);
        retained[slot(sealed.index())] = sealed;
        pending = null;
        publish();
    }

    public void sealIfOpen(IngressEvent event) {
        if (pending == null) {
            return;
        }
        Objects.requireNonNull(event, "event");
        if (event.kind() != IngressEvent.Kind.ENTER && event.kind() != IngressEvent.Kind.CANCEL) {
            throw new IllegalStateException("journal record " + pending.index() + " is open on " + event.kind());
        }
        seal(JournalOutcome.from(event));
    }

    /** The record {@link #append} opened and {@link #seal} has not finished. Null when nothing is open. */
    public JournalRecord openRecord() {
        return pending;
    }

    /**
     * Drops the open record and returns the chain to the previous link.
     * The business-logic thread calls this when the replica refuses the line, so a command
     * that was not confirmed never stays in the log. A sealed record cannot be abandoned.
     */
    public void abandon() {
        if (pending == null) {
            throw new IllegalStateException("no journal record is open");
        }
        long index = pending.index();
        int previous = pending.previousChain();
        retained[slot(index)] = null;
        chain = previous;
        appended = index - 1;
        pending = null;
        publish();
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    private void publish() {
        int kept = (int) Math.min(appended, capacity);
        long first = appended - kept + 1;
        JournalRecord[] view = new JournalRecord[kept];
        int pendingCount = 0;
        for (int i = 0; i < kept; i++) {
            long index = first + i;
            JournalRecord record = retained[slot(index)];
            if (record == null || record.index() != index) {
                throw new IllegalStateException("journal slot " + index + " is missing");
            }
            if (record.open()) {
                pendingCount++;
            }
            view[i] = record;
        }
        snapshot = new Snapshot(capacity, appended, kept, appended - kept, pendingCount, chain, List.of(view));
    }

    private int slot(long index) {
        return (int) ((index - 1) % capacity);
    }

    /**
     * A consistent view of the retained window. {@code entries} runs from the oldest retained
     * record to the newest. {@code chain} is the link of the newest line, or the genesis value
     * when the log is empty.
     */
    public record Snapshot(
            int capacity,
            long appended,
            int retained,
            long dropped,
            int pending,
            int chain,
            List<JournalRecord> entries
    ) {
        public Snapshot {
            if (capacity < 1) {
                throw new IllegalArgumentException("capacity must be positive");
            }
            if (appended < 0 || dropped < 0 || retained < 0 || pending < 0) {
                throw new IllegalArgumentException("journal counts must be non-negative");
            }
            entries = List.copyOf(entries);
            if (entries.size() != retained) {
                throw new IllegalArgumentException("retained count does not match the entries");
            }
            if (retained > capacity) {
                throw new IllegalArgumentException("retained count exceeds capacity");
            }
            if (dropped != appended - retained) {
                throw new IllegalArgumentException("dropped count does not match");
            }
            if (pending > retained) {
                throw new IllegalArgumentException("pending count exceeds retained");
            }
        }

        public static Snapshot empty(int capacity) {
            return new Snapshot(capacity, 0L, 0, 0L, 0, JournalChain.GENESIS, List.of());
        }
    }
}
