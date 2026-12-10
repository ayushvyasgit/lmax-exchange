package exchange.replicate;

import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;

import java.util.List;
import java.util.Objects;

/**
 * Where the replica cursor sits relative to the primary journal. The two snapshots are taken
 * separately, so a poll can observe a line that has been appended and not yet confirmed.
 * That waiting state is still in step: the unconfirmed suffix is exactly the open record.
 */
public record ReplicationStatus(
        boolean running,
        long confirmedIndex,
        int confirmedChain,
        long primaryAppended,
        int primaryChain,
        int pending,
        long lag,
        boolean inStep,
        boolean chainsEqual,
        boolean prefixMatches,
        boolean chainValid,
        long rejected,
        long abandoned,
        long dropped,
        int retained,
        ReplicaReject lastReject,
        String lastRejectDetail,
        long lastRejectIndex,
        long bytes,
        int capacity,
        List<ReplicaRecord> entries
) {
    public ReplicationStatus {
        entries = List.copyOf(entries);
        if (abandoned < 0) {
            throw new IllegalArgumentException("abandoned must be non-negative");
        }
    }

    public static ReplicationStatus assemble(
            Journal.Snapshot primary,
            ReplicaLog.Snapshot replica,
            long abandoned,
            boolean running
    ) {
        Objects.requireNonNull(primary, "primary");
        Objects.requireNonNull(replica, "replica");
        boolean linesMatch = replica.linesMatch(primary);
        boolean cursors = cursorsAllow(primary, replica);
        return new ReplicationStatus(
                running,
                replica.confirmed(),
                replica.chain(),
                primary.appended(),
                primary.chain(),
                primary.pending(),
                primary.appended() - replica.confirmed(),
                cursors && linesMatch,
                replica.chain() == primary.chain(),
                linesMatch && replica.chainValid(),
                replica.chainValid(),
                replica.rejected(),
                abandoned,
                replica.dropped(),
                replica.retained(),
                replica.lastReject(),
                replica.lastRejectDetail(),
                replica.lastRejectIndex(),
                replica.bytes(),
                replica.capacity(),
                replica.entries()
        );
    }

    /**
     * The replica is caught up, or it is behind by exactly the open journal records.
     * A confirmed line that is not sealed yet is also in step: the bytes are durable and the
     * outcome is still being written.
     */
    static boolean cursorsAllow(Journal.Snapshot primary, ReplicaLog.Snapshot replica) {
        long appended = primary.appended();
        int pending = primary.pending();
        long confirmed = replica.confirmed();
        if (confirmed > appended || pending > appended || pending < 0) {
            return false;
        }
        long behind = appended - confirmed;
        boolean waitingOnOpen = behind == pending;
        boolean confirmedNotSealed = pending > 0 && behind == 0;
        if (!waitingOnOpen && !confirmedNotSealed) {
            return false;
        }
        if (!replica.chainValid()) {
            return false;
        }
        if (behind == 0) {
            return replica.chain() == primary.chain();
        }
        if (confirmed == 0) {
            return replica.chain() == JournalChain.GENESIS;
        }
        for (JournalRecord record : primary.entries()) {
            if (record.index() == confirmed + 1) {
                return record.open() && record.previousChain() == replica.chain();
            }
        }
        return false;
    }
}
