package exchange.api.dto;

import java.util.List;

/**
 * The durable journal and the snapshots beside it.
 * {@code entries} are newest first. This read does not enter the input ring.
 * {@code enabled} is false when the process is keeping the log in memory only.
 */
public record DurableDto(
        boolean enabled,
        String directory,
        long appended,
        long firstIndex,
        long dropped,
        long bytes,
        String chain,
        int snapshots,
        int tornSnapshots,
        long newestSnapshotId,
        long newestSnapshotIndex,
        long recoverySnapshotId,
        long recoveryIndex,
        int suffixApplied,
        int suffixMatched,
        boolean genesis,
        long tornBytes,
        String fault,
        List<DurableEntryDto> entries
) {
}
