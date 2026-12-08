package exchange.disruptor;

/**
 * The processor was halted while a thread was waiting for a sequence to be published.
 * Callers treat this as shutdown, not as a failed command.
 */
public final class AlertException extends Exception {
    public AlertException() {
        super("sequence barrier alerted", null, false, false);
    }
}
