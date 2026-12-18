package exchange.domain;

/**
 * What the book does when an incoming order would trade with a resting order
 * of the same account. {@link #ALLOW} prints that trade and the position nets.
 * The other modes remove the overlap without a print. The instruction on the
 * incoming order is the one that applies; the resting order keeps its own
 * instruction for when it later aggresses.
 */
public enum SelfTradeMode {
    /** Print the trade. A single account nets the two legs. */
    ALLOW,
    /** Cancel the resting order and keep matching the incoming order. */
    CANCEL_RESTING,
    /** Stop the incoming order. The resting order stays. */
    CANCEL_AGGRESSOR,
    /** Cancel the resting order and stop the incoming order. */
    CANCEL_BOTH,
    /** Remove the overlap from both orders. Nothing prints. */
    DECREMENT;

    public static SelfTradeMode canonical(SelfTradeMode mode) {
        return mode == null ? ALLOW : mode;
    }

    /** A blank or missing instruction is {@link #ALLOW}. Anything else must be a mode name. */
    public static SelfTradeMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ALLOW;
        }
        try {
            return valueOf(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("unknown self-trade prevention " + raw.trim());
        }
    }
}
