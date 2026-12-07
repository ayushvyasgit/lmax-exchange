package exchange.domain;

/**
 * A mark for unrealized pnl. The mark is the integer mid when both sides are
 * present, otherwise the only side, otherwise the last trade. Unrealized pnl
 * uses the open cost, not the truncated average, so a one-tick residual stays
 * in the number.
 */
public final class Mark {
    private Mark() {
    }

    public static Long price(DepthSnapshot depth, Long lastTradeTicks) {
        if (depth == null) {
            throw new IllegalArgumentException("depth is required");
        }
        Long bid = depth.bids().isEmpty() ? null : depth.bids().get(0).priceTicks();
        Long ask = depth.asks().isEmpty() ? null : depth.asks().get(0).priceTicks();
        if (bid != null && ask != null) {
            return Math.floorDiv(bid + ask, 2);
        }
        if (bid != null) {
            return bid;
        }
        if (ask != null) {
            return ask;
        }
        if (lastTradeTicks != null && lastTradeTicks <= 0) {
            throw new IllegalArgumentException("last trade price must be positive");
        }
        return lastTradeTicks;
    }

    /** Null when the position is open and there is no mark. Flat positions are zero. */
    public static Long unrealized(Position position, Long markTicks) {
        if (position == null) {
            throw new IllegalArgumentException("position is required");
        }
        if (position.isFlat()) {
            return 0L;
        }
        if (markTicks == null) {
            return null;
        }
        if (markTicks <= 0) {
            throw new IllegalArgumentException("mark must be positive");
        }
        long qty = position.absQuantity();
        long markValue = Math.multiplyExact(markTicks, qty);
        long cost = position.openCostTicks();
        return position.netQuantity() > 0
                ? Math.subtractExact(markValue, cost)
                : Math.subtractExact(cost, markValue);
    }
}
