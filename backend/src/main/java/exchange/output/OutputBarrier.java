package exchange.output;

import exchange.disruptor.AlertException;
import exchange.disruptor.Sequence;
import exchange.disruptor.SequenceBarrier;
import exchange.disruptor.WaitStrategy;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The marshaller's view of the output ring. The published cursor has no gaps,
 * because the single producer publishes in claim order. A soft shutdown lets
 * the marshaller finish published work and then return.
 */
public final class OutputBarrier implements SequenceBarrier {
    private final WaitStrategy waitStrategy;
    private final Sequence published;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private volatile boolean alerted;

    public OutputBarrier(WaitStrategy waitStrategy, Sequence published) {
        this.waitStrategy = waitStrategy;
        this.published = published;
    }

    public long waitFor(long sequence) throws AlertException, InterruptedException {
        checkAlert();
        long available = waitStrategy.waitFor(sequence, published, this);
        if (alerted) {
            throw new AlertException();
        }
        return available;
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

    public void shutdown() {
        running.set(false);
        waitStrategy.signalAllWhenBlocking();
    }

    public void alert() {
        alerted = true;
        running.set(false);
        waitStrategy.signalAllWhenBlocking();
    }
}
