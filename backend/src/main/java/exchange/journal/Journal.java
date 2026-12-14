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
    private long floor;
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
        noteFloor();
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

    /** Seals the open record, or returns null when nothing is open. */
    public JournalRecord sealIfOpen(IngressEvent event) {
        if (pending == null) {
            return null;
        }
        Objects.requireNonNull(event, "event");
        if (event.kind() != IngressEvent.Kind.ENTER && event.kind() != IngressEvent.Kind.CANCEL) {
            throw new IllegalStateException("journal record " + pending.index() + " is open on " + event.kind());
        }
        seal(JournalOutcome.from(event));
        return retained[slot(appended)];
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
        if (appended == 0) {
            floor = 0;
        } else if (floor > appended) {
            floor = appended;
        }
        publish();
    }

    /**
     * Installs a sealed window that was read from a durable file. The tail is the
     * retained records, oldest first. {@code dropped} counts the lines that are
     * not in the tail, including a prefix the file itself no longer holds.
     * {@code chain} is the link the next line must follow.
     */
    public void restore(List<JournalRecord> tail, long dropped, int chain) {
        if (appended != 0 || pending != null || floor != 0) {
            throw new IllegalStateException("journal is not empty");
        }
        if (tail == null) {
            throw new IllegalArgumentException("tail is required");
        }
        if (dropped < 0) {
            throw new IllegalArgumentException("dropped count must not be negative");
        }
        if (tail.isEmpty()) {
            if (dropped == 0) {
                if (chain != JournalChain.GENESIS) {
                    throw new IllegalArgumentException("an empty journal has no chain");
                }
                return;
            }
            this.appended = dropped;
            this.chain = chain;
            publish();
            return;
        }
        if (tail.size() > capacity) {
            throw new IllegalArgumentException("journal tail exceeds capacity");
        }
        long first = dropped + 1;
        int rolling = tail.get(0).previousChain();
        if (dropped == 0 && rolling != JournalChain.GENESIS) {
            throw new IllegalArgumentException("the first line does not follow the genesis chain");
        }
        for (int i = 0; i < tail.size(); i++) {
            JournalRecord record = tail.get(i);
            if (record.open()) {
                throw new IllegalArgumentException("journal record " + record.index() + " is open");
            }
            if (record.index() != first + i) {
                throw new IllegalArgumentException("journal indexes are not contiguous");
            }
            if (record.previousChain() != rolling) {
                throw new IllegalArgumentException("journal chain does not link");
            }
            int next = JournalChain.link(rolling, record.line());
            if (next != record.chain()) {
                throw new IllegalArgumentException("journal checksum does not match");
            }
            rolling = next;
        }
        if (rolling != chain) {
            throw new IllegalArgumentException("journal chain does not match the tip");
        }
        long tip = tail.get(tail.size() - 1).index();
        if (tip - tail.size() != dropped) {
            throw new IllegalArgumentException("dropped count does not match");
        }
        for (JournalRecord record : tail) {
            retained[slot(record.index())] = record;
        }
        this.chain = chain;
        this.appended = tip;
        this.floor = first;
        publish();
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    private void noteFloor() {
        if (floor == 0 || floor > appended) {
            floor = appended;
        }
        if (appended - floor + 1 > capacity) {
            floor = appended - capacity + 1;
        }
    }

    private void publish() {
        int kept;
        long first;
        if (appended == 0 || floor <= 0 || floor > appended) {
            kept = 0;
            first = 1;
        } else {
            kept = (int) (appended - floor + 1);
            if (kept > capacity) {
                throw new IllegalStateException("journal window exceeds capacity");
            }
            first = floor;
        }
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
