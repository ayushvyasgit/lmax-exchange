package exchange.api.dto;

import exchange.domain.OrderType;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;

public record PlaceOrderRequest(
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        String price,
        Long quantity,
        String clientOrderId,
        String accountId,
        SelfTradeMode prevention
) {
}
