package exchange.durability;

import exchange.domain.AccountRegistry;
import exchange.domain.InstrumentRegistry;
import exchange.engine.MatchingEngine;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;
import exchange.journal.JournalReplayer;
import exchange.journal.ReplayMismatch;
import exchange.snapshot.BookImage;
import exchange.snapshot.ExchangeSnapshot;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads the newest snapshot whose suffix is still in the durable log, applies
 * that suffix, and returns the book a restart should continue from.
 * A log that still starts at the first command can be replayed with no snapshot.
 * A dropped prefix with no covering snapshot is refused: an empty book would
 * issue ids the log has already used.
 */
public final class Recovery {
    private Recovery() {
    }

    public static Loaded load(
            DurableLog log,
            SnapshotArchive archive,
            InstrumentRegistry instruments,
            AccountRegistry accounts
    ) {
        if (log == null || archive == null || instruments == null || accounts == null) {
            throw new DurableException("recovery needs a log, snapshots, and the registries");
        }
        List<JournalRecord> records = log.records();
        long fileDropped = log.dropped();
        int chain = log.chain();
        long sealed = records.isEmpty() ? fileDropped : records.get(records.size() - 1).index();
        List<ExchangeSnapshot> shots = archive.snapshots();
        for (ExchangeSnapshot shot : shots) {
            if (shot.journalIndex() > sealed) {
                throw new DurableException("snapshot " + shot.id() + " is ahead of the log");
            }
        }
        ExchangeSnapshot chosen = newest(shots, records, fileDropped, chain);
        if (chosen != null && fileDropped == 0 && (records.isEmpty() || records.get(0).index() == 1)) {
            MatchingEngine rebuilt = new MatchingEngine(instruments, accounts);
            JournalReplayer.ApplyResult prefix = JournalReplayer.apply(rebuilt, through(records, chosen.journalIndex()));
            if (!prefix.mismatches().isEmpty()
                    || prefix.matched() != prefix.compared()
                    || !rebuilt.image().equals(chosen.image())) {
                throw new DurableException("snapshot " + chosen.id() + " does not match the prefix");
            }
        }
        boolean genesis = false;
        List<JournalRecord> suffix;
        if (chosen != null) {
            suffix = after(records, chosen.journalIndex());
        } else if (fileDropped == 0) {
            genesis = !records.isEmpty();
            suffix = records;
        } else {
            throw new DurableException("dropped prefix is not covered by a snapshot");
        }
        MatchingEngine engine = new MatchingEngine(instruments, accounts);
        if (chosen != null && !chosen.image().isEmpty()) {
            try {
                engine.install(chosen.image());
            } catch (RuntimeException ex) {
                throw new DurableException("snapshot " + chosen.id() + " could not be installed");
            }
        }
        JournalReplayer.ApplyResult applied = JournalReplayer.apply(engine, suffix);
        if (!applied.mismatches().isEmpty() || applied.matched() != applied.compared()) {
            throw new DurableException("recovered book does not match the log: " + detail(applied));
        }
        long replicaBytes = 0;
        for (JournalRecord record : records) {
            replicaBytes += record.line().getBytes(StandardCharsets.UTF_8).length;
        }
        return new Loaded(
                engine.image(),
                records,
                fileDropped,
                chain,
                replicaBytes,
                shots,
                chosen == null ? 0 : chosen.id(),
                chosen == null ? 0 : chosen.journalIndex(),
                applied.compared(),
                applied.matched(),
                genesis,
                log.tornBytes(),
                archive.torn(),
                log.bytes()
        );
    }

    private static ExchangeSnapshot newest(
            List<ExchangeSnapshot> shots,
            List<JournalRecord> records,
            long fileDropped,
            int chain
    ) {
        ExchangeSnapshot best = null;
        for (ExchangeSnapshot shot : shots) {
            if (!usable(shot, records, fileDropped, chain)) {
                continue;
            }
            if (best == null
                    || shot.journalIndex() > best.journalIndex()
                    || (shot.journalIndex() == best.journalIndex() && shot.id() > best.id())) {
                best = shot;
            }
        }
        return best;
    }

    private static boolean usable(
            ExchangeSnapshot shot,
            List<JournalRecord> records,
            long fileDropped,
            int chain
    ) {
        if (shot.journalIndex() == 0) {
            return shot.journalChain() == JournalChain.GENESIS && fileDropped == 0;
        }
        if (records.isEmpty()) {
            return shot.journalIndex() == fileDropped && shot.journalChain() == chain;
        }
        long first = records.get(0).index();
        if (shot.journalIndex() == first - 1) {
            return records.get(0).previousChain() == shot.journalChain();
        }
        if (shot.journalIndex() < first) {
            return false;
        }
        JournalRecord anchor = null;
        for (JournalRecord record : records) {
            if (record.index() == shot.journalIndex()) {
                anchor = record;
                break;
            }
        }
        return anchor != null && !anchor.open() && anchor.chain() == shot.journalChain();
    }

    private static List<JournalRecord> through(List<JournalRecord> records, long index) {
        List<JournalRecord> prefix = new ArrayList<>();
        for (JournalRecord record : records) {
            if (record.index() <= index) {
                prefix.add(record);
            }
        }
        return prefix;
    }

    private static List<JournalRecord> after(List<JournalRecord> records, long index) {
        List<JournalRecord> suffix = new ArrayList<>();
        for (JournalRecord record : records) {
            if (record.index() > index) {
                suffix.add(record);
            }
        }
        return suffix;
    }

    private static String detail(JournalReplayer.ApplyResult applied) {
        if (applied.mismatches().isEmpty()) {
            return "suffix did not match";
        }
        ReplayMismatch first = applied.mismatches().get(0);
        return first.field() + " at " + first.index();
    }

    /**
     * The book a restart continues from, and the lines that have to be put
     * back into the in-memory journal and the replica.
     */
    public record Loaded(
            BookImage image,
            List<JournalRecord> records,
            long fileDropped,
            int chain,
            long replicaBytes,
            List<ExchangeSnapshot> snapshots,
            long recoverySnapshotId,
            long recoveryIndex,
            int suffixApplied,
            int suffixMatched,
            boolean genesis,
            long tornBytes,
            int tornSnapshots,
            long fileBytes
    ) {
        public Loaded {
            image = image == null ? BookImage.empty() : image;
            records = List.copyOf(records);
            snapshots = List.copyOf(snapshots);
            if (fileDropped < 0 || replicaBytes < 0 || recoverySnapshotId < 0 || recoveryIndex < 0) {
                throw new IllegalArgumentException("recovery counts must not be negative");
            }
            if (suffixApplied < 0 || suffixMatched < 0 || suffixMatched > suffixApplied) {
                throw new IllegalArgumentException("suffix counts are inconsistent");
            }
            if (tornBytes < 0 || tornSnapshots < 0 || fileBytes < 0) {
                throw new IllegalArgumentException("file counts must not be negative");
            }
        }

        public static Loaded empty() {
            return new Loaded(
                    BookImage.empty(),
                    List.of(),
                    0,
                    JournalChain.GENESIS,
                    0,
                    List.of(),
                    0,
                    0,
                    0,
                    0,
                    false,
                    0,
                    0,
                    0
            );
        }

        public long confirmed() {
            return records.isEmpty() ? fileDropped : records.get(records.size() - 1).index();
        }

        public List<JournalRecord> journalTail(int capacity) {
            if (capacity < 1) {
                throw new IllegalArgumentException("capacity must be positive");
            }
            if (records.size() <= capacity) {
                return records;
            }
            return List.copyOf(records.subList(records.size() - capacity, records.size()));
        }

        public long journalDropped(int capacity) {
            return confirmed() - journalTail(capacity).size();
        }

        public List<ExchangeSnapshot> retainedSnapshots(int capacity) {
            if (capacity < 1) {
                throw new IllegalArgumentException("capacity must be positive");
            }
            if (snapshots.size() <= capacity) {
                return snapshots;
            }
            return List.copyOf(snapshots.subList(snapshots.size() - capacity, snapshots.size()));
        }

        public long snapshotsTaken() {
            return snapshots.size();
        }
    }
}
