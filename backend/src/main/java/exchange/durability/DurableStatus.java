package exchange.durability;

import exchange.journal.JournalChain;

import java.util.List;

/**
 * A read of the durable file. It is published by the business-logic thread
 * and does not require the input ring. {@code entries} are the newest sealed
 * lines still in the file, newest first.
 */
public record DurableStatus(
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
        List<Entry> entries
) {
    public DurableStatus {
        if (directory == null) {
            throw new IllegalArgumentException("directory is required");
        }
        if (chain == null || chain.length() != 8) {
            throw new IllegalArgumentException("chain must be eight hex digits");
        }
        if (appended < 0 || firstIndex < 0 || dropped < 0 || bytes < 0 || tornBytes < 0) {
            throw new IllegalArgumentException("durable counts must not be negative");
        }
        if (snapshots < 0 || tornSnapshots < 0 || newestSnapshotId < 0 || newestSnapshotIndex < 0) {
            throw new IllegalArgumentException("snapshot counts must not be negative");
        }
        if (recoverySnapshotId < 0 || recoveryIndex < 0 || suffixApplied < 0 || suffixMatched < 0) {
            throw new IllegalArgumentException("recovery counts must not be negative");
        }
        if (suffixMatched > suffixApplied) {
            throw new IllegalArgumentException("suffix counts are inconsistent");
        }
        entries = List.copyOf(entries);
    }

    public static DurableStatus memory() {
        return new DurableStatus(
                false,
                "",
                0,
                0,
                0,
                0,
                JournalChain.hex(JournalChain.GENESIS),
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                0,
                null,
                List.of()
        );
    }

    /** One sealed line in the file. {@code orderId} is zero when the command was a fault. */
    public record Entry(long index, String chain, String line, boolean applied, long orderId) {
        public Entry {
            if (index <= 0) {
                throw new IllegalArgumentException("index must be positive");
            }
            if (chain == null || chain.length() != 8) {
                throw new IllegalArgumentException("chain must be eight hex digits");
            }
            if (line == null || line.isBlank()) {
                throw new IllegalArgumentException("line is required");
            }
            if (orderId < 0) {
                throw new IllegalArgumentException("order id must not be negative");
            }
        }
    }
}
