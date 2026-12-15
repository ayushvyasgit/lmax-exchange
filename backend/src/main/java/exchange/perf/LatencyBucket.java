package exchange.perf;

/**
 * One occupied bucket of a {@link LatencyHistogram}.
 * {@code lowerNanos} is inclusive and {@code upperNanos} is exclusive,
 * except the saturated tail, whose upper bound is {@link Long#MAX_VALUE}
 * and includes that value.
 */
public record LatencyBucket(long lowerNanos, long upperNanos, long count) {
    public LatencyBucket {
        if (lowerNanos < 0 || upperNanos <= lowerNanos) {
            throw new IllegalArgumentException("bucket bounds are invalid");
        }
        if (count <= 0) {
            throw new IllegalArgumentException("bucket count must be positive");
        }
    }
}
