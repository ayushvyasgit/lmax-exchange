package exchange.api.dto;

/** One sealed line in the durable file. {@code orderId} is zero when the command was a fault. */
public record DurableEntryDto(long index, String chain, String line, boolean applied, long orderId) {
}
