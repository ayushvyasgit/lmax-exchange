package exchange.durability;

import exchange.domain.AccountRegistry;
import exchange.domain.InstrumentRegistry;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;
import exchange.journal.JournalSink;
import exchange.snapshot.ExchangeSnapshot;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The journal file and the snapshot directory for one process. The
 * business-logic thread appends sealed lines and stores images. {@link #status()}
 * is safe to read from any thread and does not enter the input ring.
 */
public final class DurableStore implements JournalSink, AutoCloseable {
    private final Path directory;
    private final DurableLog log;
    private final SnapshotArchive archive;
    private Recovery.Loaded loaded = Recovery.Loaded.empty();
    private boolean recovered;
    private String fault;
    private volatile DurableStatus status;
    private boolean closed;

    private DurableStore(Path directory, DurableLog log, SnapshotArchive archive) {
        this.directory = directory;
        this.log = log;
        this.archive = archive;
        this.status = publish();
    }

    public static DurableStore open(Path directory) {
        if (directory == null) {
            throw new DurableException("journal directory is required");
        }
        DurableLog log = DurableLog.open(directory.resolve("journal.log"));
        try {
            SnapshotArchive archive = SnapshotArchive.open(directory.resolve("snapshots"));
            return new DurableStore(directory, log, archive);
        } catch (RuntimeException ex) {
            log.close();
            throw ex;
        }
    }

    public Recovery.Loaded recover(InstrumentRegistry instruments, AccountRegistry accounts) {
        if (recovered) {
            throw new DurableException("journal was already recovered");
        }
        loaded = Recovery.load(log, archive, instruments, accounts);
        recovered = true;
        status = publish();
        return loaded;
    }

    @Override
    public void append(JournalRecord record) {
        if (fault != null) {
            throw new DurableException(fault);
        }
        log.append(record);
        status = publish();
    }

    public void save(ExchangeSnapshot shot) {
        archive.save(shot);
        status = publish();
    }

    @Override
    public boolean faulted() {
        return fault != null;
    }

    @Override
    public void noteFault(Throwable failure) {
        if (fault != null) {
            return;
        }
        fault = failure == null || failure.getMessage() == null || failure.getMessage().isBlank()
                ? "durable journal failed"
                : failure.getMessage();
        status = publish();
    }

    public DurableStatus status() {
        return status;
    }

    public DurableLog log() {
        return log;
    }

    public SnapshotArchive archive() {
        return archive;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            log.close();
        } catch (RuntimeException ex) {
            throw new DurableException("could not close the journal", ex);
        }
    }

    private DurableStatus publish() {
        List<JournalRecord> records = log.records();
        List<DurableStatus.Entry> entries = new ArrayList<>();
        for (int i = records.size() - 1; i >= 0 && entries.size() < 8; i--) {
            JournalRecord record = records.get(i);
            boolean applied = record.outcome() != null && record.outcome().applied();
            entries.add(new DurableStatus.Entry(
                    record.index(),
                    JournalChain.hex(record.chain()),
                    record.line(),
                    applied,
                    applied ? record.outcome().orderId() : 0L
            ));
        }
        List<ExchangeSnapshot> shots = archive.snapshots();
        ExchangeSnapshot newest = shots.isEmpty() ? null : shots.get(shots.size() - 1);
        long first = records.isEmpty() ? 0L : records.get(0).index();
        return new DurableStatus(
                true,
                directory.toString(),
                log.sealed(),
                first,
                log.dropped(),
                log.bytes(),
                JournalChain.hex(log.chain()),
                shots.size(),
                archive.torn(),
                newest == null ? 0L : newest.id(),
                newest == null ? 0L : newest.journalIndex(),
                loaded.recoverySnapshotId(),
                loaded.recoveryIndex(),
                loaded.suffixApplied(),
                loaded.suffixMatched(),
                loaded.genesis(),
                log.tornBytes(),
                fault,
                entries
        );
    }
}
