package exchange.disruptor;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The consumer's view of the ring. {@code waitFor} returns the highest sequence that has been
 * published with no gap in front of it. A soft shutdown lets the consumer finish claimed work
 * and then return. An alert unblocks waiters immediately.
 */
public final class ProcessingSequenceBarrier implements SequenceBarrier {
    private final MultiProducerSequencer sequencer;
    private final WaitStrategy waitStrategy;
    private final Sequence cursor;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private volatile boolean alerted;

    public ProcessingSequenceBarrier(MultiProducerSequencer sequencer, WaitStrategy waitStrategy, Sequence cursor) {
        this.sequencer = sequencer;
        this.waitStrategy = waitStrategy;
        this.cursor = cursor;
    }

    public long waitFor(long sequence) throws AlertException, InterruptedException {
        checkAlert();
        long available = waitStrategy.waitFor(sequence, cursor, this);
        if (alerted) {
            throw new AlertException();
        }
        return sequencer.highestPublished(sequence, available);
    }

    @Override
    public void checkAlert() throws AlertException {
        if (alerted) {
            throw new AlertException();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    public boolean isAlerted() {
        return alerted;
    }

    /** Stop accepting a forever-wait once the consumer has caught the claim cursor. */
    public void shutdown() {
        running.set(false);
        waitStrategy.signalAllWhenBlocking();
    }

    /** Unblock the consumer and every publisher still parked on a slot. */
    public void alert() {
        alerted = true;
        running.set(false);
        waitStrategy.signalAllWhenBlocking();
    }
}
