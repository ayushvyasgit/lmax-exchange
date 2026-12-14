package exchange.replicate;

import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * The replica's own copy of confirmed journal lines. The replica thread is the only writer.
 * A frame is stored only after this log recomputes the checksum from the previous link and
 * the line bytes. A refusal leaves the cursor where it was. Readers take {@link #snapshot()}.
 */
public final class ReplicaLog {
    public static final int MAX_LINE = 8_192;

    private final int capacity;
    private final ReplicaRecord[] retained;
    private long confirmed;
    /** Oldest index still stored. Zero when the window is empty, even if {@code confirmed} is not. */
    private long floor;
    private int chain = JournalChain.GENESIS;
    private long bytes;
    private long rejected;
    private ReplicaReject lastReject;
    private String lastRejectDetail;
    private long lastRejectIndex;
    private volatile Snapshot snapshot;

    public ReplicaLog() {
        this(Journal.DEFAULT_CAPACITY);
    }

    public ReplicaLog(int capacity) {
        if (capacity < 1 || capacity > 1_048_576) {
            throw new IllegalArgumentException("replica capacity must be between 1 and 1048576");
        }
        this.capacity = capacity;
        this.retained = new ReplicaRecord[capacity];
        this.snapshot = Snapshot.empty(capacity);
    }

    public void confirm(ReplicaFrame frame) {
        Objects.requireNonNull(frame, "frame");
        try {
            accept(frame);
        } catch (ReplicaRejectException ex) {
            refuse(frame, ex);
            throw ex;
        }
    }

    /** Records a refusal that happened before {@link #accept} stored the line. The cursor does not move. */
    public void refuse(ReplicaFrame frame, ReplicaRejectException rejection) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(rejection, "rejection");
        rejected++;
        lastReject = rejection.reason();
        lastRejectDetail = rejection.getMessage();
        lastRejectIndex = frame.index();
        publish();
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    private void accept(ReplicaFrame frame) {
        malformed(frame.line());
        long expected = confirmed + 1;
        if (frame.index() < expected) {
            throw new ReplicaRejectException(
                    ReplicaReject.DUPLICATE,
                    "index " + frame.index() + " is already confirmed"
            );
        }
        if (frame.index() > expected) {
            throw new ReplicaRejectException(
                    ReplicaReject.GAP,
                    "expected index " + expected + " and received " + frame.index()
            );
        }
        if (frame.previousChain() != chain) {
            throw new ReplicaRejectException(
                    ReplicaReject.LINK,
                    "previous link " + JournalChain.hex(frame.previousChain())
                            + " does not follow " + JournalChain.hex(chain)
            );
        }
        int computed = JournalChain.link(chain, frame.line());
        if (computed != frame.chain()) {
            throw new ReplicaRejectException(
                    ReplicaReject.CHECKSUM,
                    "checksum " + JournalChain.hex(frame.chain())
                            + " does not match " + JournalChain.hex(computed)
            );
        }
        int size = utf8Length(frame.line());
        ReplicaRecord record = new ReplicaRecord(
                frame.index(),
                frame.ringSequence(),
                frame.previousChain(),
                frame.chain(),
                frame.line(),
                size
        );
        retained[slot(frame.index())] = record;
        chain = frame.chain();
        confirmed = frame.index();
        bytes += size;
        if (floor == 0 || floor > confirmed) {
            floor = confirmed;
        }
        if (confirmed - floor + 1 > capacity) {
            floor = confirmed - capacity + 1;
        }
        publish();
    }

    /**
     * Drops the newest confirmed line and restores the chain to the link before it.
     * The replica thread calls this when the decoded command disagrees with the object
     * on the ring, so a line the book did not apply does not stay confirmed.
     * An older index, or an empty log, is left untouched.
     */
    public void release(long index) {
        if (index != confirmed || confirmed == 0) {
            throw new IllegalStateException("cannot release index " + index + " at cursor " + confirmed);
        }
        ReplicaRecord record = retained[slot(index)];
        if (record == null || record.index() != index) {
            throw new IllegalStateException("replica slot " + index + " is missing");
        }
        long nextBytes = bytes - record.bytes();
        if (nextBytes < 0) {
            throw new IllegalStateException("replica byte count would be negative");
        }
        retained[slot(index)] = null;
        chain = record.previousChain();
        bytes = nextBytes;
        confirmed = index - 1;
        if (confirmed == 0) {
            floor = 0;
        } else if (floor > confirmed) {
            floor = confirmed + 1;
        }
        publish();
    }

    /**
     * Installs a confirmed window before the replica thread starts.
     * {@code lineBytes} counts every line still in the durable file, including
     * lines that are outside this window. An empty tail with a positive
     * {@code confirmed} is a prefix that was dropped and not kept.
     */
    public void restore(java.util.List<JournalRecord> tail, long confirmed, int chain, long lineBytes) {
        if (this.confirmed != 0 || floor != 0) {
            throw new IllegalStateException("replica is not empty");
        }
        if (tail == null) {
            throw new IllegalArgumentException("tail is required");
        }
        if (confirmed < 0 || lineBytes < 0) {
            throw new IllegalArgumentException("replica counts must be non-negative");
        }
        if (tail.isEmpty()) {
            if (confirmed == 0) {
                if (chain != JournalChain.GENESIS || lineBytes != 0) {
                    throw new IllegalArgumentException("an empty replica has no chain");
                }
                return;
            }
            this.confirmed = confirmed;
            this.chain = chain;
            this.bytes = lineBytes;
            this.floor = confirmed + 1;
            publish();
            return;
        }
        if (tail.size() > capacity) {
            throw new IllegalArgumentException("replica tail exceeds capacity");
        }
        long first = confirmed - tail.size() + 1;
        if (first <= 0) {
            throw new IllegalArgumentException("replica window does not fit");
        }
        int rolling = tail.get(0).previousChain();
        if (first == 1 && rolling != JournalChain.GENESIS) {
            throw new IllegalArgumentException("the first line does not follow the genesis chain");
        }
        ReplicaRecord[] copies = new ReplicaRecord[tail.size()];
        long counted = 0;
        for (int i = 0; i < tail.size(); i++) {
            JournalRecord record = tail.get(i);
            if (record.index() != first + i) {
                throw new IllegalArgumentException("replica indexes are not contiguous");
            }
            if (record.previousChain() != rolling) {
                throw new IllegalArgumentException("replica chain does not link");
            }
            int next = JournalChain.link(rolling, record.line());
            if (next != record.chain()) {
                throw new IllegalArgumentException("replica checksum does not match");
            }
            int size = utf8Length(record.line());
            copies[i] = new ReplicaRecord(
                    record.index(),
                    record.ringSequence(),
                    record.previousChain(),
                    record.chain(),
                    record.line(),
                    size
            );
            counted += size;
            rolling = next;
        }
        if (rolling != chain) {
            throw new IllegalArgumentException("replica chain does not match the tip");
        }
        if (lineBytes < counted) {
            throw new IllegalArgumentException("replica byte count is short");
        }
        for (ReplicaRecord copy : copies) {
            retained[slot(copy.index())] = copy;
        }
        this.confirmed = confirmed;
        this.chain = chain;
        this.bytes = lineBytes;
        this.floor = first;
        publish();
    }

    private static void malformed(String line) {
        if (line.isBlank()) {
            throw new ReplicaRejectException(ReplicaReject.MALFORMED, "line is blank");
        }
        if (line.length() > MAX_LINE) {
            throw new ReplicaRejectException(ReplicaReject.MALFORMED, "line is too long");
        }
        if (line.indexOf('\n') >= 0 || line.indexOf('\r') >= 0) {
            throw new ReplicaRejectException(ReplicaReject.MALFORMED, "line contains a break");
        }
    }

    private void publish() {
        int kept;
        long first;
        if (confirmed == 0 || floor <= 0 || floor > confirmed) {
            kept = 0;
            first = 1;
        } else {
            kept = (int) (confirmed - floor + 1);
            if (kept > capacity) {
                throw new IllegalStateException("replica window exceeds capacity");
            }
            first = floor;
        }
        ReplicaRecord[] view = new ReplicaRecord[kept];
        for (int i = 0; i < kept; i++) {
            long index = first + i;
            ReplicaRecord record = retained[slot(index)];
            if (record == null || record.index() != index) {
                throw new IllegalStateException("replica slot " + index + " is missing");
            }
            view[i] = record;
        }
        snapshot = new Snapshot(
                capacity,
                confirmed,
                kept,
                confirmed - kept,
                chain,
                bytes,
                rejected,
                lastReject,
                lastRejectDetail,
                lastRejectIndex,
                holds(view),
                List.of(view)
        );
    }

    private boolean holds(ReplicaRecord[] view) {
        if (view.length == 0) {
            if (confirmed == 0) {
                return chain == JournalChain.GENESIS;
            }
            return true;
        }
        if (confirmed == view.length && view[0].previousChain() != JournalChain.GENESIS) {
            return false;
        }
        long expectedIndex = confirmed - view.length + 1;
        int rolling = view[0].previousChain();
        for (ReplicaRecord record : view) {
            if (record.index() != expectedIndex || record.previousChain() != rolling) {
                return false;
            }
            int next = JournalChain.link(rolling, record.line());
            if (next != record.chain()) {
                return false;
            }
            rolling = next;
            expectedIndex++;
        }
        return rolling == chain && view[view.length - 1].index() == confirmed;
    }

    private int slot(long index) {
        return (int) ((index - 1) % capacity);
    }

    private static int utf8Length(String line) {
        return line.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * A consistent view of the confirmed window. {@code entries} runs from the oldest retained
     * record to the newest. {@code bytes} counts every confirmed line, including ones that
     * have fallen out of the window. {@code chain} is the link of the newest confirmed line.
     */
    public record Snapshot(
            int capacity,
            long confirmed,
            int retained,
            long dropped,
            int chain,
            long bytes,
            long rejected,
            ReplicaReject lastReject,
            String lastRejectDetail,
            long lastRejectIndex,
            boolean chainValid,
            List<ReplicaRecord> entries
    ) {
        public Snapshot {
            if (capacity < 1) {
                throw new IllegalArgumentException("capacity must be positive");
            }
            if (confirmed < 0 || dropped < 0 || retained < 0 || bytes < 0 || rejected < 0 || lastRejectIndex < 0) {
                throw new IllegalArgumentException("replica counts must be non-negative");
            }
            entries = List.copyOf(entries);
            if (entries.size() != retained) {
                throw new IllegalArgumentException("retained count does not match the entries");
            }
            if (retained > capacity) {
                throw new IllegalArgumentException("retained count exceeds capacity");
            }
            if (confirmed == 0) {
                if (retained != 0 || dropped != 0) {
                    throw new IllegalArgumentException("an empty replica has no records");
                }
            } else if (dropped != confirmed - retained) {
                throw new IllegalArgumentException("dropped count does not match");
            }
            if (rejected == 0 && lastReject != null) {
                throw new IllegalArgumentException("a reject needs a count");
            }
            if (rejected > 0 && (lastReject == null || lastRejectIndex <= 0)) {
                throw new IllegalArgumentException("a reject needs a reason and an index");
            }
        }

        public static Snapshot empty(int capacity) {
            return new Snapshot(capacity, 0L, 0, 0L, JournalChain.GENESIS, 0L, 0L, null, null, 0L, true, List.of());
        }

        public ReplicaRecord find(long index) {
            for (ReplicaRecord record : entries) {
                if (record.index() == index) {
                    return record;
                }
            }
            return null;
        }

        /**
         * The lines this replica has confirmed agree with the primary records at those indexes.
         * A primary record past the replica cursor is not a mismatch: it has not been confirmed yet.
         */
        public boolean linesMatch(Journal.Snapshot primary) {
            Objects.requireNonNull(primary, "primary");
            for (JournalRecord record : primary.entries()) {
                if (record.index() > confirmed) {
                    continue;
                }
                if (!same(find(record.index()), record)) {
                    return false;
                }
            }
            long journalFirst = primary.entries().isEmpty()
                    ? Long.MAX_VALUE
                    : primary.entries().get(0).index();
            for (ReplicaRecord copy : entries) {
                if (copy.index() < journalFirst) {
                    continue;
                }
                JournalRecord record = journalRecord(primary, copy.index());
                if (!same(copy, record)) {
                    return false;
                }
            }
            return true;
        }

        private static boolean same(ReplicaRecord copy, JournalRecord record) {
            if (copy == null || record == null) {
                return false;
            }
            return copy.line().equals(record.line())
                    && copy.chain() == record.chain()
                    && copy.previousChain() == record.previousChain()
                    && copy.ringSequence() == record.ringSequence()
                    && copy.index() == record.index();
        }

        private static JournalRecord journalRecord(Journal.Snapshot primary, long index) {
            for (JournalRecord record : primary.entries()) {
                if (record.index() == index) {
                    return record;
                }
            }
            return null;
        }
    }
}
