package exchange.domain;

public enum RejectReason {
    INVALID_QUANTITY("quantity must be a positive multiple of the lot size"),
    INVALID_PRICE("price is missing, non-positive, or off tick"),
    INVALID_ORDER("order type and time in force do not form a valid order"),
    INVALID_CLIENT_ORDER_ID("client order id must be 1 to 64 visible ASCII characters"),
    FOK_NOT_FILLABLE("fill-or-kill order could not be filled in full"),
    NO_LIQUIDITY("no opposite liquidity at a crossing price");

    private final String message;

    RejectReason(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
