package exchange.journal;

/** One place a replay disagreed with the sealed journal, or one broken link in the chain. */
public record ReplayMismatch(long index, String field, String expected, String actual) {
    public ReplayMismatch {
        if (index < 0) {
            throw new IllegalArgumentException("index must be non-negative");
        }
        if (field == null || field.isBlank()) {
            throw new IllegalArgumentException("field is required");
        }
        expected = expected == null ? "" : expected;
        actual = actual == null ? "" : actual;
    }
}
