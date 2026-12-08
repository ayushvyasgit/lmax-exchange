package exchange.ingress;

import exchange.disruptor.RingBuffer;
import exchange.domain.Order;
import exchange.engine.MatchResult;
import exchange.engine.MatchingException;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Counters for the input ring. The consumer publishes the last order command before it marks the
 * slot ready, so a publisher that has observed the result also observes that command.
 */
public final class IngressTracker {
    private final AtomicLong published = new AtomicLong();
    private final AtomicLong processed = new AtomicLong();
    private final AtomicLong entered = new AtomicLong();
    private final AtomicLong cancelled = new AtomicLong();
    private final AtomicLong applied = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong skipped = new AtomicLong();
    private final AtomicLong backpressure = new AtomicLong();
    private volatile LastCommand last = LastCommand.NONE;
    private volatile boolean running;

    public void notePublished() {
        published.incrementAndGet();
    }

    public void noteBackpressure() {
        backpressure.incrementAndGet();
    }

    public void setRunning(boolean running) {
        this.running = running;
    }

    public boolean isRunning() {
        return running;
    }

    public void onProcessed(IngressEvent event) {
        switch (event.kind()) {
            case ENTER -> entered.incrementAndGet();
            case CANCEL -> cancelled.incrementAndGet();
            case APPLY -> applied.incrementAndGet();
            case SKIP -> skipped.incrementAndGet();
            case NONE -> {
            }
        }
        RuntimeException failure = event.failure();
        if (failure != null) {
            failed.incrementAndGet();
        }
        processed.incrementAndGet();
        if (event.kind() == IngressEvent.Kind.ENTER || event.kind() == IngressEvent.Kind.CANCEL) {
            last = lastCommand(event, failure);
        }
    }

    public IngressStatus snapshot(RingBuffer<?> ring, boolean processorRunning, String waitStrategy) {
        long claim = ring.claimCursor();
        long consumed = ring.consumerSequence();
        long publishedCursor = ring.publishedCursor();
        long behind = claim - consumed;
        LastCommand command = last;
        return new IngressStatus(
                ring.capacity(),
                claim,
                publishedCursor,
                consumed,
                behind,
                ring.capacity() - behind,
                published.get(),
                processed.get(),
                entered.get(),
                cancelled.get(),
                applied.get(),
                failed.get(),
                skipped.get(),
                backpressure.get(),
                command.kind(),
                command.orderId(),
                command.symbol(),
                command.status(),
                command.engineSequence(),
                processorRunning && running,
                waitStrategy,
                ring.occupancy()
        );
    }

    private static LastCommand lastCommand(IngressEvent event, RuntimeException failure) {
        if (failure != null) {
            String status = failure instanceof MatchingException matching ? matching.code().name() : "ERROR";
            String symbol = event.order() == null ? "" : event.order().symbol();
            long orderId = event.kind() == IngressEvent.Kind.CANCEL ? event.orderId() : 0L;
            return new LastCommand(event.kind().name(), orderId, symbol, status, 0L);
        }
        MatchResult match = event.matchResult();
        if (match == null) {
            String symbol = event.order() == null ? "" : event.order().symbol();
            return new LastCommand(event.kind().name(), event.orderId(), symbol, "", 0L);
        }
        Order order = match.order();
        return new LastCommand(event.kind().name(), order.id(), order.symbol(), order.status().name(), order.sequence());
    }

    private record LastCommand(String kind, long orderId, String symbol, String status, long engineSequence) {
        private static final LastCommand NONE = new LastCommand("NONE", 0L, "", "", 0L);
    }
}
