package exchange.api.dto;

public record InstrumentDto(
        String symbol,
        String description,
        int priceScale,
        long tickSize,
        long lotSize
) {
}
