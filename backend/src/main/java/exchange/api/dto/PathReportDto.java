package exchange.api.dto;

import java.util.List;

/**
 * One timed path. Percentiles are nanoseconds. Throughput is iterations per
 * second. {@code buckets} are the occupied histogram buckets, lowest first.
 */
public record PathReportDto(
        String kind,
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
        List<LatencyBucketDto> buckets
) {
}
