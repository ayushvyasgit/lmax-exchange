package exchange.api.dto;

/** One field where a replay disagreed with the sealed record. */
public record ReplayMismatchDto(long index, String field, String expected, String actual) {
}
