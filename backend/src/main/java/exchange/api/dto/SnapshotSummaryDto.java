package exchange.api.dto;

/** One retained book image, without the orders themselves. */
public record SnapshotSummaryDto(
        long id,
        long journalIndex,
        String chain,
        long nextOrderId,
        long nextTradeId,
        long nextSequence,
        int orderCount,
        int working,
        int positionCount,
        int tradeCount
) {
}
