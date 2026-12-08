package exchange.disruptor;

/**
 * Parks the consumer on a monitor until a publisher signals, or until the barrier stops running.
 * An idle book should not spin. The cursor is re-read inside the lock so a signal that landed
 * just before {@code wait} is not lost.
 */
public final class BlockingWaitStrategy implements WaitStrategy {
    private final Object mutex = new Object();

    @Override
    public long waitFor(long sequence, Sequence cursor, SequenceBarrier barrier)
            throws AlertException, InterruptedException {
        long available = cursor.get();
        if (available < sequence) {
            synchronized (mutex) {
                while ((available = cursor.get()) < sequence) {
                    barrier.checkAlert();
                    if (!barrier.isRunning()) {
                        return available;
                    }
                    mutex.wait();
                }
            }
        }
        return available;
    }

    @Override
    public void signalAllWhenBlocking() {
        synchronized (mutex) {
            mutex.notifyAll();
        }
    }
}
