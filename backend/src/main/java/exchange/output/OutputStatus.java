package exchange.output;

/**
 * A point-in-time read of the output ring. The cursors are sampled with the
 * counters the publisher and the marshaller update. A poll can still disagree
 * by one event when a slot is claimed and not yet published, or published and
 * not yet encoded.
 */
public record OutputStatus(
        int capacity,
        long claimCursor,
        long publishedCursor,
        long consumerSequence,
        long behind,
        long free,
        long published,
        long processed,
        long markets,
        long snapshots,
        long unsubscribes,
        long messages,
        long faults,
        long backpressure,
        String lastKind,
        String lastSymbol,
        long lastEngineSequence,
        int lastTrades,
        int lastReports,
        boolean running,
        String waitStrategy,
        String occupancy
) {
}
