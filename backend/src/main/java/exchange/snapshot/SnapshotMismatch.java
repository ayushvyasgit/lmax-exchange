package exchange.snapshot;

/**
 * One place a snapshot check disagreed. {@code scope} is ANCHOR, PREFIX, SUFFIX, or IMAGE.
 * {@code index} is a journal index, an order id, or zero when the field is a cursor.
 */
public record SnapshotMismatch(String scope, long index, String field, String expected, String actual) {
    public SnapshotMismatch {
        if (scope == null || scope.isBlank()) {
            throw new IllegalArgumentException("scope is required");
        }
        if (index < 0) {
            throw new IllegalArgumentException("index must not be negative");
        }
        if (field == null || field.isBlank()) {
            throw new IllegalArgumentException("field is required");
        }
        expected = expected == null ? "" : expected;
        actual = actual == null ? "" : actual;
    }
}
