package exchange.disruptor;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/**
 * One thread claims slots by advancing a cursor. Publish is in claim order, so the consumer
 * never sees a gap and there is no availability flag array. A second thread that tries to
 * claim is rejected: the output ring has one publisher, the business-logic thread.
 */
public final class SingleProducerSequencer {
    private final int bufferSize;
    private final Sequence claimCursor = new Sequence(Sequence.INITIAL);
    private final Sequence publishedCursor = new Sequence(Sequence.INITIAL);
    private final Sequence[] gatingSequences;
    private final WaitStrategy waitStrategy;
    private final Runnable onBackpressure;
    private final AtomicReference<Thread> owner = new AtomicReference<>();
    private volatile boolean accepting = true;
    private long cachedGating = Sequence.INITIAL;

    public SingleProducerSequencer(int bufferSize, WaitStrategy waitStrategy, Sequence... gatingSequences) {
        this(bufferSize, waitStrategy, null, gatingSequences);
    }

    public SingleProducerSequencer(
            int bufferSize,
            WaitStrategy waitStrategy,
            Runnable onBackpressure,
            Sequence... gatingSequences
    ) {
        this.bufferSize = requirePowerOfTwo(bufferSize);
        this.waitStrategy = Objects.requireNonNull(waitStrategy, "waitStrategy");
        this.onBackpressure = onBackpressure == null ? () -> { } : onBackpressure;
        if (gatingSequences == null || gatingSequences.length == 0) {
            throw new IllegalArgumentException("at least one gating sequence is required");
        }
        this.gatingSequences = Arrays.copyOf(gatingSequences, gatingSequences.length);
        for (Sequence gating : this.gatingSequences) {
            Objects.requireNonNull(gating, "gating sequence");
        }
    }

    public static int requirePowerOfTwo(int capacity) {
        if (capacity < 2 || capacity > (1 << 30) || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("capacity must be a power of two from 2 to 1073741824");
        }
        return capacity;
    }

    public int bufferSize() {
        return bufferSize;
    }

    public long claimCursor() {
        return claimCursor.get();
    }

    public long publishedCursor() {
        return publishedCursor.get();
    }

    public Sequence publishedSequence() {
        return publishedCursor;
    }

    /**
     * Claim the next sequence. Only the thread that first claims may call this. The claim
     * cursor moves before the slot is published, which is the {@code +} mark on the meter.
     */
    public long next() throws InterruptedException {
        claimOwner();
        boolean parked = false;
        long next = claimCursor.get() + 1L;
        long wrapPoint = next - bufferSize;
        while (wrapPoint > cachedGating) {
            if (Thread.interrupted()) {
                throw new InterruptedException("interrupted while waiting for output ring capacity");
            }
            if (!accepting) {
                throw new IllegalStateException("output ring is closed");
            }
            long gating = minimumGating(next - 1L);
            if (wrapPoint > gating) {
                if (!parked) {
                    onBackpressure.run();
                    parked = true;
                }
                LockSupport.parkNanos(1_000L);
                continue;
            }
            cachedGating = gating;
        }
        if (!accepting) {
            throw new IllegalStateException("output ring is closed");
        }
        claimCursor.set(next);
        return next;
    }

    /**
     * Make {@code sequence} visible. Sequences must be published in order, so a later slot
     * cannot hide one that has not been published yet.
     */
    public void publish(long sequence) {
        claimOwner();
        long expected = publishedCursor.get() + 1L;
        if (sequence != expected) {
            throw new IllegalArgumentException("publish " + sequence + " but the next sequence is " + expected);
        }
        if (sequence > claimCursor.get()) {
            throw new IllegalArgumentException("sequence " + sequence + " was not claimed");
        }
        publishedCursor.set(sequence);
        waitStrategy.signalAllWhenBlocking();
    }

    /** A published sequence whose slot has not yet been claimed again. */
    public boolean isAvailable(long sequence) {
        long published = publishedCursor.get();
        return sequence <= published && sequence > published - bufferSize;
    }

    /** Unblock a producer parked on a full ring. The next claim fails closed. */
    public void halt() {
        accepting = false;
    }

    public boolean isAccepting() {
        return accepting;
    }

    private void claimOwner() {
        Thread current = Thread.currentThread();
        Thread held = owner.get();
        if (held == current) {
            return;
        }
        if (held == null && owner.compareAndSet(null, current)) {
            return;
        }
        throw new IllegalStateException("output ring has a single producer");
    }

    private long minimumGating(long minimum) {
        for (Sequence gating : gatingSequences) {
            long value = gating.get();
            if (value < minimum) {
                minimum = value;
            }
        }
        return minimum;
    }
}
