package exchange.output;

import exchange.disruptor.Sequence;
import exchange.disruptor.SingleProducerSequencer;
import exchange.disruptor.WaitStrategy;

import java.util.Arrays;
import java.util.Objects;

/**
 * A preallocated single-producer ring. {@code get} never allocates. The slot at
 * an index is reused only after the marshaller has passed the previous sequence
 * that lived there.
 */
public final class OutputRing {
    public static final int DEFAULT_CAPACITY = 1024;

    private final OutputEvent[] entries;
    private final SingleProducerSequencer sequencer;
    private final Sequence consumerSequence;

    public OutputRing(int capacity, WaitStrategy waitStrategy, Runnable onBackpressure) {
        this.consumerSequence = new Sequence(Sequence.INITIAL);
        this.sequencer = new SingleProducerSequencer(
                capacity,
                Objects.requireNonNull(waitStrategy, "waitStrategy"),
                onBackpressure,
                consumerSequence
        );
        this.entries = new OutputEvent[sequencer.bufferSize()];
        for (int index = 0; index < entries.length; index++) {
            entries[index] = new OutputEvent();
        }
    }

    public int capacity() {
        return sequencer.bufferSize();
    }

    public long claimCursor() {
        return sequencer.claimCursor();
    }

    public long publishedCursor() {
        return sequencer.publishedCursor();
    }

    public long consumerSequence() {
        return consumerSequence.get();
    }

    public Sequence consumerSequenceRef() {
        return consumerSequence;
    }

    public long next() throws InterruptedException {
        return sequencer.next();
    }

    public void publish(long sequence) {
        sequencer.publish(sequence);
    }

    public void halt() {
        sequencer.halt();
    }

    public OutputEvent get(long sequence) {
        return entries[(int) sequence & (sequencer.bufferSize() - 1)];
    }

    public Sequence publishedSequence() {
        return sequencer.publishedSequence();
    }

    /**
     * One character per physical slot. {@code .} is free, {@code +} is claimed
     * and not yet published, {@code #} is published and waiting for the marshaller.
     */
    public String occupancy() {
        int size = sequencer.bufferSize();
        char[] cells = new char[size];
        Arrays.fill(cells, '.');
        long claimed = sequencer.claimCursor();
        if (claimed < 0) {
            return new String(cells);
        }
        long consumed = consumerSequence.get();
        long published = sequencer.publishedCursor();
        long start = Math.max(0L, claimed - size + 1L);
        int mask = size - 1;
        for (long sequence = start; sequence <= claimed; sequence++) {
            int index = (int) sequence & mask;
            if (sequence <= consumed) {
                cells[index] = '.';
            } else if (sequence <= published) {
                cells[index] = '#';
            } else {
                cells[index] = '+';
            }
        }
        return new String(cells);
    }
}
