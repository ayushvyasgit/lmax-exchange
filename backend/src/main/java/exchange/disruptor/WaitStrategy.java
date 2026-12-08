package exchange.disruptor;

/**
 * How the consumer waits until the claim cursor reaches a sequence.
 * Signalling is separate so a publisher can wake a parked consumer without knowing which strategy is installed.
 */
public interface WaitStrategy {
    long waitFor(long sequence, Sequence cursor, SequenceBarrier barrier) throws AlertException, InterruptedException;

    void signalAllWhenBlocking();
}
