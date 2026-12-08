package exchange.ingress;

/**
 * A point-in-time read of the input ring. The cursors are sampled together with the counters
 * the consumer publishes before it releases a slot. Two polls can still disagree by one command
 * when a publisher is between claim and publish.
 */
public record IngressStatus(
        int capacity,
        long claimCursor,
        long publishedCursor,
        long consumerSequence,
        long behind,
        long free,
        long published,
        long processed,
        long entered,
        long cancelled,
        long applied,
        long failed,
        long skipped,
        long backpressure,
        String lastKind,
        long lastOrderId,
        String lastSymbol,
        String lastStatus,
        long lastEngineSequence,
        boolean running,
        String waitStrategy,
        String occupancy
) {
}
