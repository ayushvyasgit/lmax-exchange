package exchange.api.dto;

import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.RejectReason;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;

public record OrderDto(
        long id,
        String clientOrderId,
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        String price,
        long quantity,
        long executedQuantity,
        long leavesQuantity,
        OrderStatus status,
        RejectReason rejectReason,
        long sequence,
        String accountId,
        SelfTradeMode prevention,
        long preventedQuantity
) {
}
