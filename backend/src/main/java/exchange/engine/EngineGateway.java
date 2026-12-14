package exchange.engine;

import exchange.disruptor.BlockingWaitStrategy;
import exchange.disruptor.MultiProducerSequencer;
import exchange.disruptor.ProcessingSequenceBarrier;
import exchange.disruptor.RingBuffer;
import exchange.disruptor.Sequence;
import exchange.domain.AccountRegistry;
import exchange.domain.Instrument;
import exchange.domain.InstrumentRegistry;
import exchange.domain.NewOrder;
import exchange.durability.DurableStatus;
import exchange.durability.DurableStore;
import exchange.durability.Recovery;
import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.ingress.IngressProcessor;
import exchange.ingress.IngressStatus;
import exchange.ingress.IngressTracker;
import exchange.journal.Journal;
import exchange.journal.JournalReplayer;
import exchange.journal.JournalStage;
import exchange.journal.ReplayReport;
import exchange.replicate.ReplicaLog;
import exchange.replicate.ReplicationStage;
import exchange.snapshot.ExchangeSnapshot;
import exchange.snapshot.SnapshotChecker;
import exchange.snapshot.SnapshotMissingException;
import exchange.snapshot.SnapshotReport;
import exchange.snapshot.SnapshotStore;
import exchange.replicate.ReplicationStatus;
import exchange.replicate.Replicator;
import exchange.unmarshal.UnmarshalStatus;
import exchange.unmarshal.UnmarshalTracker;
import exchange.unmarshal.UnmarshallStage;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Multi-producer input ring in front of the single-threaded matching engine.
 * HTTP threads claim a preallocated {@link IngressEvent}, publish it, and block on that slot
 * until the business-logic thread has written the {@link MatchResult}. The book has no locks.
 * The journal stores the command line, then the replica thread recomputes its checksum.
 * The business-logic thread decodes that confirmed line and applies the decoded command.
 * A disagreement drops the open record and the replica's copy, so the book does not change.
 * A replica refusal drops the open record before the decode. The outcome is sealed before
 * the slot is marked ready. A command running on the processor must not call back into the gateway.
 */
public final class EngineGateway implements AutoCloseable {
    public static final String WAIT_STRATEGY = "blocking";

    private final RingBuffer<IngressEvent> ring;
    private final ProcessingSequenceBarrier barrier;
    private final IngressTracker tracker;
    private final IngressProcessor processor;
    private final Journal journal;
    private final Replicator replicator;
    private final UnmarshalTracker unmarshalTracker;
    private final SnapshotStore snapshots = new SnapshotStore();
    private final DurableStore durable;
    private final InstrumentRegistry instruments;
    private final AccountRegistry accounts;
    private final AtomicBoolean open = new AtomicBoolean(true);

    public EngineGateway(MatchingEngine engine) {
        this(engine, RingBuffer.DEFAULT_CAPACITY, List.of());
    }

    public EngineGateway(MatchingEngine engine, int capacity, List<IngressHandler> aheadOfMatch) {
        this(engine, capacity, aheadOfMatch, Replicator.create());
    }

    /**
     * Starts and closes {@code replicator}. The caller leaves it unstarted. A pause on that
     * replicator runs on the replica thread and must not call back into this gateway.
     */
    public EngineGateway(
            MatchingEngine engine,
            int capacity,
            List<IngressHandler> aheadOfMatch,
            Replicator replicator
    ) {
        this(engine, capacity, aheadOfMatch, List.of(), replicator);
    }

    /**
     * {@code afterConfirm} runs after the replica has acked the line and before that line is
     * decoded. A handler that rewrites the claimed object makes the bytes disagree. The book
     * then does not change. The handlers must not call back into this gateway.
     */
    public EngineGateway(
            MatchingEngine engine,
            int capacity,
            List<IngressHandler> aheadOfMatch,
            List<IngressHandler> afterConfirm,
            Replicator replicator
    ) {
        this(engine, capacity, aheadOfMatch, afterConfirm, replicator, null, null);
    }

    /**
     * Opens the journal directory, installs the newest snapshot whose suffix is
     * still in the file, and continues on {@code engine}. The directory is
     * created when it is missing. A dropped prefix with no covering snapshot
     * refuses to start.
     */
    public static EngineGateway open(MatchingEngine engine, Path directory) {
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(directory, "directory");
        DurableStore store = DurableStore.open(directory);
        try {
            Recovery.Loaded loaded = store.recover(
                    new InstrumentRegistry(engine.instruments()),
                    new AccountRegistry(engine.accounts())
            );
            if (!loaded.image().isEmpty()) {
                engine.install(loaded.image());
            }
            ReplicaLog replicaLog = new ReplicaLog();
            replicaLog.restore(
                    loaded.journalTail(Journal.DEFAULT_CAPACITY),
                    loaded.confirmed(),
                    loaded.chain(),
                    loaded.replicaBytes()
            );
            Replicator replicator = new Replicator(replicaLog, frame -> {
            });
            return new EngineGateway(
                    engine,
                    RingBuffer.DEFAULT_CAPACITY,
                    List.of(),
                    List.of(),
                    replicator,
                    store,
                    loaded
            );
        } catch (RuntimeException ex) {
            store.close();
            throw ex;
        }
    }

    private EngineGateway(
            MatchingEngine engine,
            int capacity,
            List<IngressHandler> aheadOfMatch,
            List<IngressHandler> afterConfirm,
            Replicator replicator,
            DurableStore store,
            Recovery.Loaded loaded
    ) {
        Objects.requireNonNull(engine, "engine");
        this.replicator = Objects.requireNonNull(replicator, "replicator");
        this.durable = store;
        List<IngressHandler> between = List.copyOf(afterConfirm);
        this.instruments = new InstrumentRegistry(engine.instruments());
        this.accounts = new AccountRegistry(engine.accounts());
        this.journal = new Journal();
        if (loaded != null) {
            journal.restore(
                    loaded.journalTail(Journal.DEFAULT_CAPACITY),
                    loaded.journalDropped(Journal.DEFAULT_CAPACITY),
                    loaded.chain()
            );
            snapshots.restore(
                    loaded.retainedSnapshots(SnapshotStore.DEFAULT_CAPACITY),
                    loaded.snapshotsTaken()
            );
        }
        this.unmarshalTracker = new UnmarshalTracker();
        JournalStage stage = new JournalStage(journal, store);
        ReplicationStage replication = new ReplicationStage(journal, replicator);
        UnmarshallStage unmarshall = new UnmarshallStage(journal, replicator, unmarshalTracker);
        List<IngressHandler> ahead = new ArrayList<>(aheadOfMatch.size() + between.size() + 3);
        ahead.addAll(aheadOfMatch);
        ahead.add(stage);
        ahead.add(replication);
        ahead.addAll(between);
        ahead.add(unmarshall);
        this.tracker = new IngressTracker();
        BlockingWaitStrategy waitStrategy = new BlockingWaitStrategy();
        Sequence consumerSequence = new Sequence(Sequence.INITIAL);
        MultiProducerSequencer sequencer = new MultiProducerSequencer(
                capacity,
                waitStrategy,
                tracker::noteBackpressure,
                consumerSequence
        );
        this.ring = new RingBuffer<>(sequencer, consumerSequence, IngressEvent::new);
        this.barrier = new ProcessingSequenceBarrier(sequencer, waitStrategy, sequencer.cursorSequence());
        this.processor = new IngressProcessor(ring, barrier, consumerSequence, engine, ahead, List.of(stage), tracker);
        this.replicator.start();
        try {
            this.processor.start();
        } catch (RuntimeException ex) {
            this.replicator.close();
            throw ex;
        }
    }

    public static EngineGateway create() {
        return new EngineGateway(MatchingEngine.withDefaults());
    }

    public MatchResult submit(NewOrder order) {
        Objects.requireNonNull(order, "order");
        MatchResult result = publish(event -> event.enter(order), IngressEvent::matchResult);
        if (result == null) {
            throw new IllegalStateException("enter command produced no result");
        }
        return result;
    }

    public MatchResult cancel(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        MatchResult result = publish(event -> event.cancel(orderId), IngressEvent::matchResult);
        if (result == null) {
            throw new IllegalStateException("cancel command produced no result");
        }
        return result;
    }

    public <T> T execute(Function<MatchingEngine, T> action) {
        Objects.requireNonNull(action, "action");
        return publish(event -> event.apply(action), event -> {
            @SuppressWarnings("unchecked")
            T value = (T) event.value();
            return value;
        });
    }

    public IngressStatus status() {
        return tracker.snapshot(ring, barrier.isRunning(), WAIT_STRATEGY);
    }

    public Journal.Snapshot journalSnapshot() {
        return journal.snapshot();
    }

    public ReplayReport replayJournal() {
        return JournalReplayer.replay(journal.snapshot(), instruments, accounts);
    }

    /**
     * Captures the book at the sealed journal index. This runs on the business-logic thread,
     * so the image and the index are one cut. The catalog published afterwards is read
     * without entering the ring.
     */
    public ExchangeSnapshot takeSnapshot() {
        return execute(engine -> {
            ExchangeSnapshot shot = snapshots.take(engine.image(), journal.snapshot());
            if (durable != null) {
                durable.save(shot);
            }
            return shot;
        });
    }

    /** The durable file. This read does not enter the input ring. A memory gateway reports itself disabled. */
    public DurableStatus durability() {
        return durable == null ? DurableStatus.memory() : durable.status();
    }

    public SnapshotStore.Catalog snapshotCatalog() {
        return snapshots.catalog();
    }

    public Optional<ExchangeSnapshot> snapshot(long id) {
        return snapshots.find(id);
    }

    /**
     * Installs the image on a fresh engine, replays the journal lines after it, and compares
     * that book with the live one. The live image is read on the business-logic thread.
     */
    public SnapshotReport checkSnapshot(long id) {
        ExchangeSnapshot shot = snapshots.find(id).orElseThrow(() -> new SnapshotMissingException(id));
        return execute(engine -> SnapshotChecker.check(shot, journal.snapshot(), engine.image(), instruments, accounts));
    }

    /** A read of the replica cursor. This does not enter the input ring. */
    public ReplicationStatus replicationStatus() {
        return replicator.status(journal.snapshot());
    }

    /** The last decoded command and the reject counters. This does not enter the input ring. */
    public UnmarshalStatus unmarshalStatus() {
        return unmarshalTracker.snapshot();
    }

    public List<Instrument> instruments() {
        return instruments.all();
    }

    @Override
    public void close() {
        if (!open.compareAndSet(true, false)) {
            return;
        }
        try {
            processor.shutdown();
            replicator.close();
            try {
                if (!processor.awaitTermination(2, TimeUnit.SECONDS)) {
                    processor.halt();
                    replicator.close();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                processor.halt();
                replicator.close();
            }
        } finally {
            if (durable != null) {
                durable.close();
            }
        }
    }

    private <T> T publish(Consumer<IngressEvent> fill, Function<IngressEvent, T> reader) {
        if (!open.get()) {
            throw new IllegalStateException("gateway is closed");
        }
        final long sequence;
        try {
            sequence = ring.next();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for ring capacity", interrupted);
        }
        IngressEvent event = ring.get(sequence);
        boolean armed = false;
        try {
            event.prepare(sequence);
            fill.accept(event);
            armed = true;
        } finally {
            if (!armed) {
                event.skip();
            }
            ring.publish(sequence);
            tracker.notePublished();
        }
        try {
            event.awaitReady(barrier::isAlerted);
            RuntimeException failure = event.failure();
            if (failure != null) {
                throw failure;
            }
            return reader.apply(event);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the business logic processor", interrupted);
        } finally {
            event.markTaken();
        }
    }
}
