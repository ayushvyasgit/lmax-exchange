package exchange.journal;

/** A journal line that is not the canonical encoding. Replay stops on this rather than guessing. */
public final class JournalFormatException extends IllegalArgumentException {
    public JournalFormatException(String message) {
        super(message);
    }
}
