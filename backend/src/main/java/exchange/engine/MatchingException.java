package exchange.engine;

/** A command the engine understood but will not apply. The book is unchanged. */
public final class MatchingException extends RuntimeException {
    public enum Code {
        UNKNOWN_INSTRUMENT,
        UNKNOWN_ACCOUNT,
        DUPLICATE_CLIENT_ORDER_ID,
        UNKNOWN_ORDER,
        ORDER_NOT_WORKING
    }

    private final Code code;

    public MatchingException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
