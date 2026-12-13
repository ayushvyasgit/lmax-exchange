package exchange.api.dto;

import java.util.List;

/**
 * A recovery check. {@code agrees} means the image plus the journal lines after it
 * rebuild the live book. {@code prefixChecked} means the image itself was rebuilt from
 * the log, which is only possible when nothing has dropped out of the window.
 */
public record SnapshotCheckDto(
        long id,
        long journalIndex,
        String chain,
        long liveAppended,
        long liveDropped,
        boolean anchored,
        boolean recoverable,
        boolean prefixChecked,
        int suffixApplied,
        int suffixMatched,
        boolean imageAgrees,
        boolean agrees,
        List<SnapshotMismatchDto> mismatches
) {
}
