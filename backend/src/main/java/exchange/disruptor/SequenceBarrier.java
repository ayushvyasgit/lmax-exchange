package exchange.disruptor;

/**
 * What a {@link WaitStrategy} is allowed to observe while it parks: whether the
 * processor is still accepting work, and whether a hard halt has been raised.
 */
public interface SequenceBarrier {
    void checkAlert() throws AlertException;

    boolean isRunning();
}
