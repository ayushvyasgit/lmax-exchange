package exchange.api.dto;

import exchange.domain.Side;

public record TradeDto(
        long tradeId,
        String symbol,
        String price,
        long quantity,
        long aggressorOrderId,
        long restingOrderId,
        Side aggressorSide,
        long sequence
) {
}
