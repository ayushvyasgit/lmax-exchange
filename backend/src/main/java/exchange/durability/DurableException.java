package exchange.durability;

/**
 * The durable log or a snapshot file could not be read, written, or recovered.
 * The book is left where it was. A caller that sees this after a command was
 * matched must not append another line: the file and the book would diverge.
 */
public final class DurableException extends RuntimeException {
    public DurableException(String message) {
        super(message);
    }

    public DurableException(String message, Throwable cause) {
        super(message, cause);
    }
}
