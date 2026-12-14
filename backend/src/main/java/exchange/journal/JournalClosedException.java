package exchange.journal;

/** The durable file has failed. Later commands are refused so the book cannot move ahead of the log. */
public final class JournalClosedException extends RuntimeException {
    public JournalClosedException() {
        super("durable journal is closed");
    }
}
