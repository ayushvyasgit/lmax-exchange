package exchange.api.dto;

import java.util.List;

/** The snapshot ring. Entries are newest first. This read does not enter the input ring. */
public record SnapshotCatalogDto(
        int capacity,
        long taken,
        int retained,
        long dropped,
        List<SnapshotSummaryDto> entries
) {
}
