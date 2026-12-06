package exchange.api.dto;

import java.util.List;

public record OrdersDto(String symbol, List<OrderDto> orders) {
}
