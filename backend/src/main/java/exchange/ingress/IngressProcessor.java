package exchange.ingress;

import exchange.disruptor.AlertException;
import exchange.disruptor.ProcessingSequenceBarrier;
import exchange.disruptor.RingBuffer;
import exchange.disruptor.Sequence;
import exchange.engine.MatchingEngine;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * The single consumer of the input ring. It runs every stage, then the matching handler,
 * then the observers, then waits until the publisher has copied the result out of the slot
 * before advancing the gating sequence. That wait is what keeps a reused slot from being
 * overwritten early. Observers see the outcome and must not call back into the gateway.
 */
public final class IngressProcessor implements Runnable {
    private final RingBuffer<IngressEvent> ring;
    private final ProcessingSequenceBarrier barrier;
    private final Sequence consumerSequence;
    private final MatchingEngine engine;
    private final List<IngressHandler> ahead;
    private final List<IngressObserver> after;
    private final MatchingHandler matching = new MatchingHandler();
    private final IngressTracker tracker;
    private final Thread thread;

    public IngressProcessor(
            RingBuffer<IngressEvent> ring,
            ProcessingSequenceBarrier barrier,
            Sequence consumerSequence,
            MatchingEngine engine,
            List<IngressHandler> ahead,
            List<IngressObserver> after,
            IngressTracker tracker
    ) {
        this.ring = Objects.requireNonNull(ring, "ring");
        this.barrier = Objects.requireNonNull(barrier, "barrier");
        this.consumerSequence = Objects.requireNonNull(consumerSequence, "consumerSequence");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.ahead = List.copyOf(ahead);
        this.after = List.copyOf(after);
        this.tracker = Objects.requireNonNull(tracker, "tracker");
        this.thread = new Thread(this, "business-logic-processor");
        this.thread.setDaemon(true);
    }

    public void start() {
        tracker.setRunning(true);
        thread.start();
    }

    public void shutdown() {
        barrier.shutdown();
    }

    public void halt() {
        barrier.alert();
        thread.interrupt();
    }

    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        thread.join(unit.toMillis(timeout));
        return !thread.isAlive();
    }

    @Override
    public void run() {
        tracker.setRunning(true);
        try {
            loop();
        } finally {
            tracker.setRunning(false);
            barrier.alert();
        }
    }

    private void loop() {
        long nextSequence = consumerSequence.get() + 1;
        while (true) {
            if (!barrier.isRunning() && consumerSequence.get() >= ring.claimCursor()) {
                return;
            }
            final long available;
            try {
                available = barrier.waitFor(nextSequence);
            } catch (AlertException alert) {
                return;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (available < nextSequence) {
                if (!barrier.isRunning()) {
                    return;
                }
                LockSupport.parkNanos(1_000L);
                continue;
            }
            while (nextSequence <= available) {
                dispatch(ring.get(nextSequence), nextSequence);
                nextSequence++;
            }
        }
    }

    private void notifyAfter(IngressEvent event, long sequence) {
        for (IngressObserver observer : after) {
            try {
                observer.afterEvent(event, sequence);
            } catch (RuntimeException ex) {
                if (event.failure() == null && event.matchResult() == null && event.value() == null) {
                    event.storeFailure(ex);
                }
            }
        }
    }

    private void dispatch(IngressEvent event, long sequence) {
        try {
            if (event.kind() == IngressEvent.Kind.SKIP) {
                event.storeValue(null);
            } else {
                try {
                    for (IngressHandler handler : ahead) {
                        handler.onEvent(event, sequence);
                    }
                    matching.apply(engine, event);
                } catch (RuntimeException ex) {
                    event.storeFailure(ex);
                } catch (Error error) {
                    event.storeFailure(new IllegalStateException("business logic processor failed", error));
                    throw error;
                }
            }
        } finally {
            notifyAfter(event, sequence);
            tracker.onProcessed(event);
            event.markReady();
        }
        if (event.kind() != IngressEvent.Kind.SKIP) {
            event.awaitTaken(barrier::isAlerted);
        }
        consumerSequence.set(sequence);
    }
}
