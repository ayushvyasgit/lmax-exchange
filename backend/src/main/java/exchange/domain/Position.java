package exchange.domain;

/**
 * Net position for one account and symbol. Quantity is signed: positive is long,
 * negative is short. {@code openCostTicks} is the cost of the open quantity in
 * price-ticks times lots, so a long of 2 at 100.00 (scale 2) costs {@code 20000}.
 * The average is that cost divided by the open quantity, truncating toward zero.
 * Realized pnl uses the same tick-times-lot unit and is signed.
 */
public record Position(
        String accountId,
        String symbol,
        long netQuantity,
        long openCostTicks,
        long averagePriceTicks,
        long realizedPnlTicks,
        long buyQuantity,
        long sellQuantity,
        int tradeCount,
        long sequence
) {
    public Position {
        accountId = AccountIds.canonical(accountId);
        if (accountId == null) {
            throw new IllegalArgumentException("account id is required");
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        symbol = symbol.trim().toUpperCase();
        if (openCostTicks < 0 || averagePriceTicks < 0) {
            throw new IllegalArgumentException("open cost and average price must not be negative");
        }
        if (buyQuantity < 0 || sellQuantity < 0 || tradeCount < 0 || sequence < 0) {
            throw new IllegalArgumentException("quantities, trade count, and sequence must not be negative");
        }
        if (netQuantity == 0) {
            if (openCostTicks != 0 || averagePriceTicks != 0) {
                throw new IllegalArgumentException("a flat position has no open cost");
            }
        } else {
            long abs = Math.abs(netQuantity);
            if (openCostTicks == 0 || averagePriceTicks != openCostTicks / abs) {
                throw new IllegalArgumentException("average price does not match the open cost");
            }
        }
    }

    public String exposure() {
        if (netQuantity > 0) {
            return "LONG";
        }
        if (netQuantity < 0) {
            return "SHORT";
        }
        return "FLAT";
    }

    public boolean isFlat() {
        return netQuantity == 0;
    }

    public long absQuantity() {
        return Math.abs(netQuantity);
    }
}
