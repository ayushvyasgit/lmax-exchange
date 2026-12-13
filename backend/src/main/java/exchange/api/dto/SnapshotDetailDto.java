package exchange.api.dto;

import java.util.List;

/** A book image and the journal index it was taken at. */
public record SnapshotDetailDto(
        long id,
        long journalIndex,
        String chain,
        long nextOrderId,
        long nextTradeId,
        long nextSequence,
        int orderCount,
        int working,
        int positionCount,
        int tradeCount,
        List<OrderDto> orders,
        List<PositionDto> positions,
        List<SnapshotBookDto> books
) {
}
