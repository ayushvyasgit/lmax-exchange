package exchange.unmarshal;

/**
 * The first field where the confirmed journal line and the command on the input ring disagree.
 * {@link #LINE} means the bytes are not a command at all.
 */
public enum UnmarshalReject {
    LINE,
    KIND,
    SYMBOL,
    SIDE,
    TYPE,
    TIME_IN_FORCE,
    PRICE,
    QUANTITY,
    CLIENT_ORDER_ID,
    ACCOUNT,
    PREVENTION,
    ORDER_ID
}
