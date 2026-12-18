package exchange.domain;

public enum ExecType {
    NEW,
    TRADE,
    CANCELLED,
    EXPIRED,
    REJECTED,
    /** Quantity removed because it would have traded with the same account. */
    PREVENTED
}
