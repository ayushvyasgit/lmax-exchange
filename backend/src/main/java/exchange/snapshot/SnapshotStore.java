package exchange.snapshot;

import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A small ring of book images, each anchored at the journal index it was taken.
 * The business-logic thread is the only writer. {@link #catalog()} is published
 * with a volatile write, so a reader does not enter the input ring.
 */
public final class SnapshotStore {
    public static final int DEFAULT_CAPACITY = 8;

    private final int capacity;
    private final ExchangeSnapshot[] slots;
    private int size;
    private int start;
    private long taken;
    private long nextId = 1;
    private volatile Catalog catalog;

    public SnapshotStore() {
        this(DEFAULT_CAPACITY);
    }

    public SnapshotStore(int capacity) {
        if (capacity < 1 || capacity > 64) {
            throw new IllegalArgumentException("snapshot capacity must be between 1 and 64");
        }
        this.capacity = capacity;
        this.slots = new ExchangeSnapshot[capacity];
        this.catalog = new Catalog(capacity, 0, 0, 0, List.of());
    }

    public ExchangeSnapshot take(BookImage image, Journal.Snapshot journal) {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(journal, "journal");
        if (journal.pending() != 0) {
            throw new IllegalStateException("a journal record is still open");
        }
        if (journal.appended() == 0) {
            if (journal.chain() != JournalChain.GENESIS || journal.dropped() != 0 || journal.retained() != 0) {
                throw new IllegalArgumentException("an empty journal is not at the origin");
            }
        } else if (!sealedTip(journal)) {
            throw new IllegalArgumentException("the journal tip is not sealed");
        }
        ExchangeSnapshot shot = new ExchangeSnapshot(nextId, journal.appended(), journal.chain(), image);
        nextId++;
        if (size == capacity) {
            slots[start] = null;
            start = (start + 1) % capacity;
            size--;
        }
        slots[(start + size) % capacity] = shot;
        size++;
        taken++;
        publish();
        return shot;
    }

    public Catalog catalog() {
        return catalog;
    }

    /**
     * Installs images that were read from disk. {@code oldestFirst} is the
     * retained ring. {@code taken} counts every image that was stored, including
     * ones that no longer fit in the ring.
     */
    public void restore(List<ExchangeSnapshot> oldestFirst, long taken) {
        if (this.taken != 0 || size != 0) {
            throw new IllegalStateException("snapshots are not empty");
        }
        if (oldestFirst == null) {
            throw new IllegalArgumentException("snapshots are required");
        }
        if (oldestFirst.size() > capacity) {
            throw new IllegalArgumentException("snapshot tail exceeds capacity");
        }
        if (taken < oldestFirst.size()) {
            throw new IllegalArgumentException("taken count is behind the ring");
        }
        long previous = 0;
        for (ExchangeSnapshot shot : oldestFirst) {
            if (shot.id() <= previous) {
                throw new IllegalArgumentException("snapshot ids must increase");
            }
            previous = shot.id();
        }
        for (ExchangeSnapshot shot : oldestFirst) {
            slots[size] = shot;
            size++;
        }
        if (!oldestFirst.isEmpty()) {
            nextId = oldestFirst.get(oldestFirst.size() - 1).id() + 1;
        }
        this.taken = taken;
        publish();
    }

    public Optional<ExchangeSnapshot> find(long id) {
        if (id <= 0) {
            return Optional.empty();
        }
        for (ExchangeSnapshot shot : catalog.entries()) {
            if (shot.id() == id) {
                return Optional.of(shot);
            }
        }
        return Optional.empty();
    }

    private void publish() {
        List<ExchangeSnapshot> newestFirst = new ArrayList<>(size);
        for (int i = size - 1; i >= 0; i--) {
            newestFirst.add(slots[(start + i) % capacity]);
        }
        catalog = new Catalog(capacity, taken, size, taken - size, List.copyOf(newestFirst));
    }

    private static boolean sealedTip(Journal.Snapshot journal) {
        if (journal.entries().isEmpty()) {
            return false;
        }
        JournalRecord tip = journal.entries().get(journal.entries().size() - 1);
        return tip.index() == journal.appended() && tip.chain() == journal.chain() && !tip.open();
    }

    /**
     * The retained images, newest first. {@code taken} counts every image ever stored.
     * {@code dropped} counts the ones that fell out of the ring.
     */
    public record Catalog(int capacity, long taken, int retained, long dropped, List<ExchangeSnapshot> entries) {
        public Catalog {
            if (capacity < 1) {
                throw new IllegalArgumentException("capacity must be positive");
            }
            if (retained < 0 || retained > capacity || taken < 0 || dropped < 0) {
                throw new IllegalArgumentException("snapshot catalog is inconsistent");
            }
            if (dropped != taken - retained) {
                throw new IllegalArgumentException("dropped count does not match");
            }
            entries = List.copyOf(entries);
            if (entries.size() != retained) {
                throw new IllegalArgumentException("retained count does not match the entries");
            }
        }
    }
}
