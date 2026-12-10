package exchange.replicate;

import exchange.disruptor.Sequence;

import java.util.Objects;

/**
 * A single-producer ring of journal frames. The business-logic thread is the only publisher.
 * The replica thread is the only consumer. A full ring parks the publisher until the consumer
 * takes a slot. Closing the ring wakes both sides.
 */
public final class ReplicaRing implements AutoCloseable {
    private final ReplicaFrame[] slots;
    private final int mask;
    private final int capacity;
    private final Sequence published = new Sequence(Sequence.INITIAL);
    private final Sequence consumed = new Sequence(Sequence.INITIAL);
    private final Object mutex = new Object();
    private boolean closed;

    public ReplicaRing(int capacity) {
        if (capacity < 1 || capacity > 65_536 || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("replica ring capacity must be a power of two");
        }
        this.capacity = capacity;
        this.mask = capacity - 1;
        this.slots = new ReplicaFrame[capacity];
    }

    public int capacity() {
        return capacity;
    }

    public long publish(ReplicaFrame frame) throws InterruptedException {
        Objects.requireNonNull(frame, "frame");
        long sequence = published.get() + 1;
        long wrap = sequence - capacity;
        synchronized (mutex) {
            while (consumed.get() < wrap && !closed) {
                mutex.wait();
            }
            if (closed) {
                throw new IllegalStateException("replica ring is closed");
            }
        }
        slots[(int) (sequence & mask)] = frame;
        published.set(sequence);
        synchronized (mutex) {
            mutex.notifyAll();
        }
        return sequence;
    }

    /**
     * The next delivery, or null when the ring has been closed and nothing is left.
     * {@code sequence} is the ring ticket. A retried journal index gets a new ticket,
     * so an earlier refusal cannot be mistaken for the new ack.
     */
    public Delivery take() throws InterruptedException {
        long sequence = consumed.get() + 1;
        synchronized (mutex) {
            while (published.get() < sequence && !closed) {
                mutex.wait();
            }
            if (published.get() < sequence) {
                return null;
            }
        }
        int index = (int) (sequence & mask);
        ReplicaFrame frame = slots[index];
        if (frame == null) {
            throw new IllegalStateException("replica slot " + sequence + " is empty");
        }
        slots[index] = null;
        consumed.set(sequence);
        synchronized (mutex) {
            mutex.notifyAll();
        }
        return new Delivery(sequence, frame);
    }

    /** One claimed slot. {@code sequence} starts at zero and increases by one. */
    public record Delivery(long sequence, ReplicaFrame frame) {
        public Delivery {
            if (sequence < 0) {
                throw new IllegalArgumentException("sequence must be non-negative");
            }
            Objects.requireNonNull(frame, "frame");
        }
    }

    @Override
    public void close() {
        synchronized (mutex) {
            closed = true;
            mutex.notifyAll();
        }
    }
}
