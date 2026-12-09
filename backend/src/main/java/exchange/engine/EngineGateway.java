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
import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.ingress.IngressProcessor;
import exchange.ingress.IngressStatus;
import exchange.ingress.IngressTracker;
import exchange.journal.Journal;
import exchange.journal.JournalReplayer;
import exchange.journal.JournalStage;
import exchange.journal.ReplayReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Multi-producer input ring in front of the single-threaded matching engine.
 * HTTP threads claim a preallocated {@link IngressEvent}, publish it, and block on that slot
 * until the business-logic thread has written the {@link MatchResult}. The book has no locks.
 * The journal is the last stage before the match: the command line is stored before the book
 * changes, and the outcome is sealed before the slot is marked ready. A command running on the
 * processor must not call back into the gateway.
 */
public final class EngineGateway implements AutoCloseable {
    public static final String WAIT_STRATEGY = "blocking";

    private final RingBuffer<IngressEvent> ring;
    private final ProcessingSequenceBarrier barrier;
    private final IngressTracker tracker;
    private final IngressProcessor processor;
    private final Journal journal;
    private final InstrumentRegistry instruments;
    private final AccountRegistry accounts;
    private final AtomicBoolean open = new AtomicBoolean(true);

    public EngineGateway(MatchingEngine engine) {
        this(engine, RingBuffer.DEFAULT_CAPACITY, List.of());
    }

    public EngineGateway(MatchingEngine engine, int capacity, List<IngressHandler> aheadOfMatch) {
        Objects.requireNonNull(engine, "engine");
        this.instruments = new InstrumentRegistry(engine.instruments());
        this.accounts = new AccountRegistry(engine.accounts());
        this.journal = new Journal();
        JournalStage stage = new JournalStage(journal);
        List<IngressHandler> ahead = new ArrayList<>(aheadOfMatch.size() + 1);
        ahead.addAll(aheadOfMatch);
        ahead.add(stage);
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
        this.processor.start();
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

    public List<Instrument> instruments() {
        return instruments.all();
    }

    @Override
    public void close() {
        if (!open.compareAndSet(true, false)) {
            return;
        }
        processor.shutdown();
        try {
            if (!processor.awaitTermination(2, TimeUnit.SECONDS)) {
                processor.halt();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            processor.halt();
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
