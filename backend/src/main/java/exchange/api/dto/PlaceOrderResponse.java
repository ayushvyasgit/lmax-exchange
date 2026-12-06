package exchange.api.dto;

import java.util.List;

public record PlaceOrderResponse(OrderDto order, List<TradeDto> trades, List<ExecutionReportDto> reports) {
}
