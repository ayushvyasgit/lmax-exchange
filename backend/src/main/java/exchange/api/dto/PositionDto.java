package exchange.api.dto;

/**
 * A position as the wire sees it. Prices and pnl are decimal strings in the
 * instrument's scale. {@code openCost} is the cost of the open quantity, in
 * the same unit as {@code realizedPnl}. A flat position has a null average.
 */
public record PositionDto(
        String accountId,
        String symbol,
        long netQuantity,
        String exposure,
        String averagePrice,
        String openCost,
        String realizedPnl,
        String unrealizedPnl,
        String markPrice,
        long buyQuantity,
        long sellQuantity,
        int tradeCount,
        long sequence
) {
}
