package exchange.api.dto;

import java.util.List;

public record PositionsDto(String account, List<PositionDto> positions) {
}
