package exchange.snapshot;

import java.util.List;

/**
 * Whether a stored image, plus the journal lines after it, still equals the live book.
 * {@code prefixChecked} is true when the retained window starts at the first command,
 * so the image itself was rebuilt from those lines and compared.
 * A dropped prefix is not rebuilt. The image is the base, and only the suffix is applied.
 */
public record SnapshotReport(
        long snapshotId,
        long journalIndex,
        int journalChain,
        long liveAppended,
        long liveDropped,
        boolean anchored,
        boolean recoverable,
        boolean prefixChecked,
        int suffixApplied,
        int suffixMatched,
        boolean imageAgrees,
        boolean agrees,
        List<SnapshotMismatch> mismatches
) {
    public SnapshotReport {
        if (snapshotId <= 0 || journalIndex < 0 || liveAppended < 0 || liveDropped < 0) {
            throw new IllegalArgumentException("snapshot counts must not be negative");
        }
        if (suffixApplied < 0 || suffixMatched < 0 || suffixMatched > suffixApplied) {
            throw new IllegalArgumentException("suffix counts are inconsistent");
        }
        mismatches = List.copyOf(mismatches);
        if (agrees && (!anchored || !recoverable || !imageAgrees || suffixMatched != suffixApplied || !mismatches.isEmpty())) {
            throw new IllegalArgumentException("an agreeing check has no mismatch");
        }
    }
}
