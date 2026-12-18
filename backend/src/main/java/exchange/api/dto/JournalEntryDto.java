package exchange.api.dto;

import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;

import java.util.List;

/** One journal record, newest calls ask for these with the newest record first. */
public record JournalEntryDto(
        long index,
        long ringSequence,
        String kind,
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        String price,
        Long quantity,
        String clientOrderId,
        String accountId,
        Long cancelOrderId,
        boolean sealed,
        boolean applied,
        Long orderId,
        String status,
        Long engineSequence,
        List<Long> tradeIds,
        String rejectReason,
        String fault,
        String faultMessage,
        String line,
        String checksum,
        String prevention
) {
}
