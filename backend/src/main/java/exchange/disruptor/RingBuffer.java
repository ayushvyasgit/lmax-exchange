package exchange.disruptor;

import java.util.Arrays;
import java.util.Objects;

/**
 * A preallocated ring. {@code get} never allocates: the event at an index is reused after the
 * consumer has passed the previous sequence that lived there.
 */
public final class RingBuffer<T> {
    public static final int DEFAULT_CAPACITY = 1024;

    private final Object[] entries;
    private final MultiProducerSequencer sequencer;
    private final Sequence consumerSequence;

    public RingBuffer(MultiProducerSequencer sequencer, Sequence consumerSequence, EventFactory<T> factory) {
        this.sequencer = Objects.requireNonNull(sequencer, "sequencer");
        this.consumerSequence = Objects.requireNonNull(consumerSequence, "consumerSequence");
        EventFactory<T> events = Objects.requireNonNull(factory, "factory");
        this.entries = new Object[sequencer.bufferSize()];
        for (int index = 0; index < entries.length; index++) {
            entries[index] = Objects.requireNonNull(events.newInstance(), "event");
        }
    }

    public int capacity() {
        return sequencer.bufferSize();
    }

    public long claimCursor() {
        return sequencer.cursor();
    }

    public long consumerSequence() {
        return consumerSequence.get();
    }

    public Sequence consumerSequenceRef() {
        return consumerSequence;
    }

    /**
     * The highest contiguous published sequence. When the ring is idle this equals the consumer
     * sequence, including the initial {@code -1}.
     */
    public long publishedCursor() {
        long claimed = sequencer.cursor();
        long consumed = consumerSequence.get();
        if (claimed < consumed) {
            return consumed;
        }
        return sequencer.highestPublished(consumed + 1, claimed);
    }

    public long next() throws InterruptedException {
        return sequencer.next();
    }

    public void publish(long sequence) {
        sequencer.publish(sequence);
    }

    @SuppressWarnings("unchecked")
    public T get(long sequence) {
        return (T) entries[(int) sequence & sequencer.mask()];
    }

    /**
     * One character per physical slot. {@code .} is free, {@code +} is claimed and not yet
     * published, {@code #} is published and waiting for the consumer. The character at an index
     * describes the latest sequence that maps to that index.
     */
    public String occupancy() {
        int size = sequencer.bufferSize();
        char[] cells = new char[size];
        Arrays.fill(cells, '.');
        long claimed = sequencer.cursor();
        if (claimed < 0) {
            return new String(cells);
        }
        long consumed = consumerSequence.get();
        long start = Math.max(0L, claimed - size + 1L);
        int mask = sequencer.mask();
        for (long sequence = start; sequence <= claimed; sequence++) {
            int index = (int) sequence & mask;
            if (sequence <= consumed) {
                cells[index] = '.';
            } else if (sequencer.isAvailable(sequence)) {
                cells[index] = '#';
            } else {
                cells[index] = '+';
            }
        }
        return new String(cells);
    }
}
