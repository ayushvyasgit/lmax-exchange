package exchange.unmarshal;

/**
 * The confirmed line cannot be applied. The book has not changed. {@code index} is the journal
 * record that was open when the line was decoded.
 */
public final class UnmarshalException extends RuntimeException {
    private final UnmarshalReject reason;
    private final long index;

    public UnmarshalException(UnmarshalReject reason, long index, String detail) {
        super(detail);
        if (reason == null) {
            throw new IllegalArgumentException("reason is required");
        }
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        if (detail == null || detail.isBlank()) {
            throw new IllegalArgumentException("detail is required");
        }
        this.reason = reason;
        this.index = index;
    }

    public UnmarshalReject reason() {
        return reason;
    }

    public long index() {
        return index;
    }
}
