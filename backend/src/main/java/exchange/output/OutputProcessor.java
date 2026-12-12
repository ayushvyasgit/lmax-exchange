package exchange.output;

import exchange.disruptor.AlertException;
import exchange.disruptor.Sequence;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * The single consumer of the output ring. It encodes on its own thread and
 * advances the gating sequence only after the handler has returned, which is
 * what keeps a reused slot from being overwritten early.
 */
public final class OutputProcessor implements Runnable {
    private final OutputRing ring;
    private final OutputBarrier barrier;
    private final Sequence consumerSequence;
    private final OutputHandler handler;
    private final OutputTracker tracker;
    private final Thread thread;

    public OutputProcessor(
            OutputRing ring,
            OutputBarrier barrier,
            Sequence consumerSequence,
            OutputHandler handler,
            OutputTracker tracker
    ) {
        this.ring = Objects.requireNonNull(ring, "ring");
        this.barrier = Objects.requireNonNull(barrier, "barrier");
        this.consumerSequence = Objects.requireNonNull(consumerSequence, "consumerSequence");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.tracker = Objects.requireNonNull(tracker, "tracker");
        this.thread = new Thread(this, "output-processor");
        this.thread.setDaemon(true);
    }

    public void start() {
        tracker.setRunning(true);
        thread.start();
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
        long nextSequence = consumerSequence.get() + 1L;
        while (true) {
            if (!barrier.isRunning() && caughtUp(nextSequence)) {
                return;
            }
            final long available;
            try {
                available = barrier.waitFor(nextSequence);
            } catch (AlertException alert) {
                return;
            } catch (InterruptedException interrupted) {
                if (!barrier.isRunning()) {
                    Thread.currentThread().interrupt();
                    return;
                }
                continue;
            }
            if (available < nextSequence) {
                if (!barrier.isRunning() && caughtUp(nextSequence)) {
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

    private boolean caughtUp(long nextSequence) {
        return ring.publishedCursor() < nextSequence && ring.claimCursor() == ring.publishedCursor();
    }

    private void dispatch(OutputEvent event, long sequence) {
        int delivered = 0;
        try {
            if (event.kind() == OutputEvent.Kind.MARKET
                    || event.kind() == OutputEvent.Kind.SNAPSHOT
                    || event.kind() == OutputEvent.Kind.UNSUBSCRIBE) {
                delivered = handler.onEvent(event);
            }
        } catch (RuntimeException ex) {
            tracker.noteFault();
            delivered = 0;
        } finally {
            tracker.onProcessed(Math.max(0, delivered));
            event.release();
        }
        consumerSequence.set(sequence);
    }
}
