package exchange.journal;

import java.util.List;

/**
 * The result of replaying a journal snapshot into a fresh engine.
 * {@code complete} means the snapshot is the sealed log from the first command, so a match
 * against it is a statement about the whole book. A dropped or still-open window is not replayed.
 */
public record ReplayReport(
        long appended,
        int retained,
        long dropped,
        int pending,
        boolean chainValid,
        boolean complete,
        int compared,
        int matched,
        List<ReplayMismatch> mismatches
) {
    public ReplayReport {
        if (appended < 0 || dropped < 0 || retained < 0 || pending < 0) {
            throw new IllegalArgumentException("replay counts must be non-negative");
        }
        if (compared < 0 || matched < 0 || matched > compared) {
            throw new IllegalArgumentException("replay counts are inconsistent");
        }
        mismatches = List.copyOf(mismatches);
    }

    public boolean agrees() {
        return chainValid && complete && mismatches.isEmpty() && matched == compared;
    }
}
