package exchange.api.dto;

/**
 * The command decoded from one confirmed journal line. {@code price} is the instrument's
 * decimal string, or null for a market order and for a cancel. {@code priceTicks} is the
 * integer on the line. {@code cancelOrderId} is set only for a cancel.
 */
public record DecodedCommandDto(
        long index,
        String kind,
        String symbol,
        String side,
        String type,
        String timeInForce,
        String price,
        Long priceTicks,
        Long quantity,
        String clientOrderId,
        String accountId,
        Long cancelOrderId,
        String line,
        String prevention
) {
}
