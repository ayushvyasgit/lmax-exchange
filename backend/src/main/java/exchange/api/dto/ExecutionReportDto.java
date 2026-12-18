package exchange.api.dto;

import exchange.domain.ExecType;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.RejectReason;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;

public record ExecutionReportDto(
        long orderId,
        String clientOrderId,
        String symbol,
        String accountId,
        ExecType execType,
        OrderStatus orderStatus,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        String price,
        long orderQuantity,
        long lastQuantity,
        String lastPrice,
        long cumulativeQuantity,
        long leavesQuantity,
        Long tradeId,
        RejectReason rejectReason,
        String text,
        long sequence,
        SelfTradeMode prevention,
        long preventedQuantity
) {
}
