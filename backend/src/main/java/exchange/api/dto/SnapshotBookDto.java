package exchange.api.dto;

import java.util.List;

/** One symbol inside a snapshot. Resting ids are price-time order. Trades are oldest first. */
public record SnapshotBookDto(
        String symbol,
        long sequence,
        List<Long> resting,
        List<TradeDto> trades
) {
}
