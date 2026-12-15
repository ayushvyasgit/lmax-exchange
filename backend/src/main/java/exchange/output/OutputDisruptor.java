package exchange.output;

import exchange.disruptor.BlockingWaitStrategy;
import exchange.domain.Instrument;
import exchange.engine.MarketListener;
import exchange.engine.MarketUpdate;
import exchange.engine.MatchingEngine;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Publishes book events onto a single-producer ring and encodes them on a
 * second thread. The business-logic thread copies the publication and returns.
 * It does not build JSON and it does not write a socket. A full ring parks
 * that thread until the marshaller moves, which is the backpressure counted
 * on the output cursor.
 */
public final class OutputDisruptor implements MarketListener, AutoCloseable {
    public static final String WAIT_STRATEGY = "blocking";

    private final OutputRing ring;
    private final OutputBarrier barrier;
    private final OutputTracker tracker = new OutputTracker();
    private final OutputProcessor processor;
    private final AtomicBoolean open = new AtomicBoolean(true);

    public OutputDisruptor(OutputHandler handler) {
        this(handler, OutputRing.DEFAULT_CAPACITY);
    }

    public OutputDisruptor(OutputHandler handler, int capacity) {
        Objects.requireNonNull(handler, "handler");
        BlockingWaitStrategy waitStrategy = new BlockingWaitStrategy();
        this.ring = new OutputRing(capacity, waitStrategy, tracker::noteBackpressure);
        this.barrier = new OutputBarrier(waitStrategy, ring.publishedSequence());
        this.processor = new OutputProcessor(ring, barrier, ring.consumerSequenceRef(), handler, tracker);
        this.processor.start();
    }

    @Override
    public void onMarket(MatchingEngine engine, MarketUpdate update) {
        Instrument instrument = engine.requireInstrument(update.symbol());
        MarketPublication publication = new MarketPublication(
                instrument,
                update.sequence(),
                update.depth(),
                update.trades(),
                update.reports(),
                Quotes.of(engine, update.positions())
        );
        claim(event -> event.market(publication));
    }

    public void publishSnapshot(SnapshotPublication snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        claim(event -> event.snapshot(snapshot));
    }

    public void publishUnsubscribe(long sessionId) {
        claim(event -> event.unsubscribe(sessionId));
    }

    public OutputStatus status() {
        return tracker.snapshot(ring, barrier.isRunning(), WAIT_STRATEGY);
    }

    /** Spin until the marshaller has encoded every published slot. */
    public void awaitIdle(long timeout, TimeUnit unit) {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        while (ring.consumerSequence() < ring.publishedCursor() || ring.claimCursor() > ring.publishedCursor()) {
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException(
                        "output processor did not catch the publisher at claim "
                                + ring.claimCursor()
                                + " published "
                                + ring.publishedCursor()
                                + " consumer "
                                + ring.consumerSequence()
                );
            }
            Thread.onSpinWait();
        }
    }

    @Override
    public void close() {
        if (!open.compareAndSet(true, false)) {
            return;
        }
        barrier.shutdown();
        try {
            if (!processor.awaitTermination(2, TimeUnit.SECONDS)) {
                barrier.alert();
                ring.halt();
                processor.awaitTermination(1, TimeUnit.SECONDS);
            }
        } catch (InterruptedException ex) {
            barrier.alert();
            ring.halt();
            Thread.currentThread().interrupt();
        }
    }

    private void claim(Consumer<OutputEvent> fill) {
        if (!open.get()) {
            tracker.noteFault();
            return;
        }
        final long sequence;
        try {
            sequence = ring.next();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            tracker.noteFault();
            return;
        } catch (IllegalStateException ex) {
            tracker.noteFault();
            return;
        }
        OutputEvent event = ring.get(sequence);
        event.prepare(sequence);
        try {
            fill.accept(event);
        } catch (RuntimeException ex) {
            event.fault(ex.getMessage());
        }
        // Count the slot before it is visible. A fast marshaller releases the
        // publication as soon as it has encoded, and that clear must not race
        // the tracker read.
        tracker.notePublished(event);
        ring.publish(sequence);
    }
}
