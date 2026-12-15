package exchange.perf;

import java.util.List;
import java.util.Objects;

/**
 * One path's samples. Percentiles are nanoseconds, already clamped to the exact
 * minimum and maximum. Throughput is iterations per second over the measurement
 * loop, including the histogram update that follows each sample. The sample
 * itself is only the command.
 */
public record PathReport(
        PathKind kind,
        long samples,
        long elapsedNanos,
        long throughput,
        long minNanos,
        long maxNanos,
        long meanNanos,
        long p50Nanos,
        long p90Nanos,
        long p99Nanos,
        long p999Nanos,
        int fills,
        int failures,
        boolean ok,
        String fault,
        List<LatencyBucket> buckets
) {
    public PathReport {
        Objects.requireNonNull(kind, "kind");
        if (samples < 0 || elapsedNanos < 0 || throughput < 0) {
            throw new IllegalArgumentException("path counts must be non-negative");
        }
        if (fills < 0 || failures < 0) {
            throw new IllegalArgumentException("fill counts must be non-negative");
        }
        if (samples > 0 && (minNanos < 0 || maxNanos < minNanos || meanNanos < 0)) {
            throw new IllegalArgumentException("latency summary is out of range");
        }
        buckets = buckets == null ? List.of() : List.copyOf(buckets);
    }

    public static PathReport of(
            PathKind kind,
            LatencyHistogram histogram,
            long elapsedNanos,
            int fills,
            int failures,
            String fault
    ) {
        Objects.requireNonNull(histogram, "histogram");
        if (histogram.isEmpty()) {
            String reason = fault == null ? "no samples" : fault;
            return new PathReport(kind, 0, Math.max(0, elapsedNanos), 0, 0, 0, 0, 0, 0, 0, 0, fills, failures, false, reason, List.of());
        }
        long min = histogram.min();
        long max = histogram.max();
        long mean = histogram.mean();
        long p50 = clamp(histogram.percentile(0.50), min, max);
        long p90 = Math.max(p50, clamp(histogram.percentile(0.90), min, max));
        long p99 = Math.max(p90, clamp(histogram.percentile(0.99), min, max));
        long p999 = Math.max(p99, clamp(histogram.percentile(0.999), min, max));
        long throughput = elapsedNanos <= 0 ? 0 : (histogram.count() * 1_000_000_000L) / elapsedNanos;
        boolean ok = fault == null && failures == 0;
        return new PathReport(
                kind,
                histogram.count(),
                elapsedNanos,
                throughput,
                min,
                max,
                mean,
                p50,
                p90,
                p99,
                p999,
                fills,
                failures,
                ok,
                fault,
                histogram.buckets()
        );
    }

    private static long clamp(double value, long min, long max) {
        long rounded = Math.round(value);
        if (rounded < min) {
            return min;
        }
        if (rounded > max) {
            return max;
        }
        return rounded;
    }
}
