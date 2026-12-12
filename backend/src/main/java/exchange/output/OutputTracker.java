package exchange.output;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Counters for the output ring. The publisher records the last publication
 * before it returns to the book, so a caller that has been handed its match
 * result can already see that publication. The marshaller adds to
 * {@code messages} after it encodes.
 */
public final class OutputTracker {
    private final AtomicLong published = new AtomicLong();
    private final AtomicLong processed = new AtomicLong();
    private final AtomicLong markets = new AtomicLong();
    private final AtomicLong snapshots = new AtomicLong();
    private final AtomicLong unsubscribes = new AtomicLong();
    private final AtomicLong messages = new AtomicLong();
    private final AtomicLong faults = new AtomicLong();
    private final AtomicLong backpressure = new AtomicLong();
    private volatile LastPublication last = LastPublication.NONE;
    private volatile boolean running;

    public void notePublished(OutputEvent event) {
        published.incrementAndGet();
        switch (event.kind()) {
            case MARKET -> markets.incrementAndGet();
            case SNAPSHOT -> snapshots.incrementAndGet();
            case UNSUBSCRIBE -> unsubscribes.incrementAndGet();
            case FAULT -> faults.incrementAndGet();
            case NONE -> {
            }
        }
        last = LastPublication.from(event);
    }

    public void noteFault() {
        faults.incrementAndGet();
    }

    public void noteBackpressure() {
        backpressure.incrementAndGet();
    }

    public void onProcessed(int delivered) {
        processed.incrementAndGet();
        if (delivered > 0) {
            messages.addAndGet(delivered);
        }
    }

    public void setRunning(boolean running) {
        this.running = running;
    }

    public OutputStatus snapshot(OutputRing ring, boolean processorRunning, String waitStrategy) {
        long claim = ring.claimCursor();
        long consumed = ring.consumerSequence();
        long publishedCursor = ring.publishedCursor();
        long behind = claim - consumed;
        LastPublication publication = last;
        return new OutputStatus(
                ring.capacity(),
                claim,
                publishedCursor,
                consumed,
                behind,
                ring.capacity() - behind,
                published.get(),
                processed.get(),
                markets.get(),
                snapshots.get(),
                unsubscribes.get(),
                messages.get(),
                faults.get(),
                backpressure.get(),
                publication.kind,
                publication.symbol,
                publication.sequence,
                publication.trades,
                publication.reports,
                processorRunning && running,
                waitStrategy,
                ring.occupancy()
        );
    }

    private record LastPublication(String kind, String symbol, long sequence, int trades, int reports) {
        static final LastPublication NONE = new LastPublication("NONE", "", 0L, 0, 0);

        static LastPublication from(OutputEvent event) {
            return switch (event.kind()) {
                case MARKET -> new LastPublication(
                        "MARKET",
                        event.market().symbol(),
                        event.market().sequence(),
                        event.market().trades().size(),
                        event.market().reports().size()
                );
                case SNAPSHOT -> new LastPublication(
                        "SNAPSHOT",
                        event.snapshot().symbol(),
                        event.snapshot().book().sequence(),
                        event.snapshot().trades().size(),
                        event.snapshot().reports().size()
                );
                case UNSUBSCRIBE -> new LastPublication("UNSUBSCRIBE", "", 0L, 0, 0);
                case FAULT -> new LastPublication("FAULT", "", 0L, 0, 0);
                case NONE -> NONE;
            };
        }
    }
}
