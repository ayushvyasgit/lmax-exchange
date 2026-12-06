package exchange.domain;

import java.util.Optional;

/** Structural checks that do not look at the book. The engine still enforces them. */
public final class OrderValidator {
    public static final int MAX_CLIENT_ORDER_ID_LENGTH = 64;
    public static final long MAX_QUANTITY = 1_000_000_000L;

    private OrderValidator() {
    }

    public static Optional<RejectReason> validate(NewOrder order, Instrument instrument) {
        if (order.side() == null || order.type() == null || order.timeInForce() == null) {
            return Optional.of(RejectReason.INVALID_ORDER);
        }
        if (order.clientOrderId() != null && !order.clientOrderId().isBlank()) {
            if (!isValidClientOrderId(order.clientOrderId().trim())) {
                return Optional.of(RejectReason.INVALID_CLIENT_ORDER_ID);
            }
        }
        if (order.quantity() <= 0 || order.quantity() > MAX_QUANTITY || order.quantity() % instrument.lotSize() != 0) {
            return Optional.of(RejectReason.INVALID_QUANTITY);
        }
        if (order.type() == OrderType.MARKET) {
            if (order.priceTicks() != null) {
                return Optional.of(RejectReason.INVALID_PRICE);
            }
            return Optional.empty();
        }
        if (order.type() != OrderType.LIMIT) {
            return Optional.of(RejectReason.INVALID_ORDER);
        }
        Long price = order.priceTicks();
        if (price == null || price <= 0 || !Price.isTickAligned(price, instrument.tickSize())) {
            return Optional.of(RejectReason.INVALID_PRICE);
        }
        return Optional.empty();
    }

    /** Blank ids are absent. The caller has already rejected an illegal id. */
    public static String canonicalClientOrderId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    public static boolean isValidClientOrderId(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_CLIENT_ORDER_ID_LENGTH) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x21 || c > 0x7e) {
                return false;
            }
        }
        return true;
    }
}
