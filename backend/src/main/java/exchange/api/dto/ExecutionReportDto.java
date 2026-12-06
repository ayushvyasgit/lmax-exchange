package exchange.api.dto;

import exchange.domain.ExecType;
import exchange.domain.OrderStatus;
import exchange.domain.RejectReason;
import exchange.domain.Side;

public record ExecutionReportDto(
        long orderId,
        String clientOrderId,
        String symbol,
        ExecType execType,
        OrderStatus orderStatus,
        Side side,
        long lastQuantity,
        String lastPrice,
        long cumulativeQuantity,
        long leavesQuantity,
        Long tradeId,
        RejectReason rejectReason,
        String text,
        long sequence
) {
}
