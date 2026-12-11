package exchange.replicate;

import exchange.journal.Journal;
import exchange.journal.JournalRecord;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hands each journal line to the replica thread and waits for that thread to recompute the
 * checksum. The wait is the replication barrier: the caller, which is the business-logic
 * thread, does not match the command until the ack names this index.
 */
public final class Replicator implements AutoCloseable {
    public static final int RING_CAPACITY = 64;

    private final ReplicaLog log;
    private final ReplicaRing ring;
    private final ReplicaVerdict verdict;
    private final ReplicaProcessor processor;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final AtomicLong abandoned = new AtomicLong();

    public static Replicator create() {
        return new Replicator(new ReplicaLog(), frame -> {
        });
    }

    public static Replicator create(ReplicaPause pause) {
        return new Replicator(new ReplicaLog(), pause);
    }

    public Replicator(ReplicaLog log, ReplicaPause pause) {
        this.log = Objects.requireNonNull(log, "log");
        Objects.requireNonNull(pause, "pause");
        this.ring = new ReplicaRing(RING_CAPACITY);
        this.verdict = new ReplicaVerdict();
        this.processor = new ReplicaProcessor(ring, log, verdict, pause);
    }

    public void start() {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("replicator is already started");
        }
        processor.start();
    }

    public void replicate(JournalRecord record) {
        replicate(ReplicaFrame.copy(record));
    }

    /**
     * Forgets a line the replica has just confirmed. The business-logic thread calls this
     * when the decoded command disagrees with the object on the ring, and waits for the ack.
     */
    public void release(long index) {
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        replicate(ReplicaFrame.release(index));
    }

    public void replicate(ReplicaFrame frame) {
        Objects.requireNonNull(frame, "frame");
        if (!started.get() || !open.get()) {
            throw new ReplicationException(ReplicaReject.CLOSED, frame.index(), "replicator is not running");
        }
        final long ticket;
        try {
            ticket = ring.publish(frame);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ReplicationException(ReplicaReject.CLOSED, frame.index(), "interrupted while publishing");
        } catch (IllegalStateException ex) {
            throw new ReplicationException(ReplicaReject.CLOSED, frame.index(), ex.getMessage());
        }
        ReplicaVerdict.Decision decision;
        try {
            decision = verdict.await(ticket);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ReplicationException(ReplicaReject.CLOSED, frame.index(), "interrupted while waiting for the replica");
        }
        if (!decision.accepted()) {
            ReplicaReject reason = decision.reason() == null ? ReplicaReject.FAULT : decision.reason();
            throw new ReplicationException(reason, frame.index(), decision.detail());
        }
    }

    public void noteAbandoned() {
        abandoned.incrementAndGet();
    }

    public ReplicationStatus status(Journal.Snapshot primary) {
        return ReplicationStatus.assemble(primary, log.snapshot(), abandoned.get(), processor.running());
    }

    @Override
    public void close() {
        if (!open.compareAndSet(true, false)) {
            return;
        }
        ring.close();
        if (started.get()) {
            processor.interrupt();
            try {
                if (!processor.awaitTermination(2, TimeUnit.SECONDS)) {
                    processor.interrupt();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        verdict.close();
    }
}
