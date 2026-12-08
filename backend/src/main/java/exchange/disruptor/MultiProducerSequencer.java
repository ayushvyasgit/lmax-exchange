package exchange.disruptor;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.locks.LockSupport;

/**
 * Several producers claim slots with a CAS on the cursor. A slot is not visible to the consumer
 * until {@link #publish(long)} stamps its availability flag, so a publisher that claimed a later
 * sequence cannot hide a gap in front of it.
 */
public final class MultiProducerSequencer {
    private final int bufferSize;
    private final int mask;
    private final int indexShift;
    private final Sequence cursor = new Sequence(Sequence.INITIAL);
    private final AtomicIntegerArray availableBuffer;
    private final Sequence[] gatingSequences;
    private final WaitStrategy waitStrategy;
    private final Runnable onBackpressure;
    private volatile long gatingSequenceCache = Sequence.INITIAL;

    public MultiProducerSequencer(int bufferSize, WaitStrategy waitStrategy, Sequence... gatingSequences) {
        this(bufferSize, waitStrategy, null, gatingSequences);
    }

    public MultiProducerSequencer(
            int bufferSize,
            WaitStrategy waitStrategy,
            Runnable onBackpressure,
            Sequence... gatingSequences
    ) {
        this.bufferSize = requirePowerOfTwo(bufferSize);
        this.mask = this.bufferSize - 1;
        this.indexShift = Integer.numberOfTrailingZeros(this.bufferSize);
        this.waitStrategy = Objects.requireNonNull(waitStrategy, "waitStrategy");
        this.onBackpressure = onBackpressure == null ? () -> { } : onBackpressure;
        if (gatingSequences == null || gatingSequences.length == 0) {
            throw new IllegalArgumentException("at least one gating sequence is required");
        }
        this.gatingSequences = Arrays.copyOf(gatingSequences, gatingSequences.length);
        for (Sequence gating : this.gatingSequences) {
            Objects.requireNonNull(gating, "gating sequence");
        }
        this.availableBuffer = new AtomicIntegerArray(this.bufferSize);
        for (int index = 0; index < this.bufferSize; index++) {
            this.availableBuffer.set(index, -1);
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

    public int mask() {
        return mask;
    }

    public long cursor() {
        return cursor.get();
    }

    public Sequence cursorSequence() {
        return cursor;
    }

    public long next() throws InterruptedException {
        return next(1);
    }

    public long next(int n) throws InterruptedException {
        if (n < 1 || n > bufferSize) {
            throw new IllegalArgumentException("claim size must be between 1 and " + bufferSize);
        }
        boolean parked = false;
        long current;
        long next;
        while (true) {
            if (Thread.interrupted()) {
                throw new InterruptedException("interrupted while waiting for ring capacity");
            }
            current = cursor.get();
            next = current + n;
            long wrapPoint = next - bufferSize;
            long cachedGating = gatingSequenceCache;
            if (wrapPoint > cachedGating || cachedGating > current) {
                long gating = minimumGating(current);
                if (wrapPoint > gating) {
                    if (!parked) {
                        onBackpressure.run();
                        parked = true;
                    }
                    LockSupport.parkNanos(1_000L);
                    continue;
                }
                gatingSequenceCache = gating;
            } else if (cursor.compareAndSet(current, next)) {
                break;
            }
        }
        return next;
    }

    public void publish(long sequence) {
        availableBuffer.set(index(sequence), availabilityFlag(sequence));
        waitStrategy.signalAllWhenBlocking();
    }

    public boolean isAvailable(long sequence) {
        return availableBuffer.get(index(sequence)) == availabilityFlag(sequence);
    }

    /**
     * Highest sequence {@code <= availableSequence} that is published, walking forward from
     * {@code lowerBound}. A hole returns the sequence just before the hole so the consumer
     * does not jump a claim that has not been published yet.
     */
    public long highestPublished(long lowerBound, long availableSequence) {
        for (long sequence = lowerBound; sequence <= availableSequence; sequence++) {
            if (!isAvailable(sequence)) {
                return sequence - 1;
            }
        }
        return availableSequence;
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

    private int index(long sequence) {
        return ((int) sequence) & mask;
    }

    private int availabilityFlag(long sequence) {
        return (int) (sequence >>> indexShift);
    }
}
