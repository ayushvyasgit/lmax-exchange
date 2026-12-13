package exchange.api.dto;

/** One disagreement found while checking a snapshot against the journal and the live book. */
public record SnapshotMismatchDto(
        String scope,
        long index,
        String field,
        String expected,
        String actual
) {
}
