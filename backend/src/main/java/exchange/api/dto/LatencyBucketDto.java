package exchange.api.dto;

/** One occupied latency bucket. {@code lowerNanos} is inclusive. */
public record LatencyBucketDto(long lowerNanos, long upperNanos, long count) {
}
