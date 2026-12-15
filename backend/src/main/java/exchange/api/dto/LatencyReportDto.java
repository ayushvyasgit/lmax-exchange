package exchange.api.dto;

import exchange.perf.LatencyBucket;
import exchange.perf.LatencyReport;
import exchange.perf.PathReport;

import java.util.ArrayList;
import java.util.List;

/**
 * The latest probe. {@code running} means a later probe has not finished.
 * Reading this does not enter the input ring, and the probe it describes
 * does not either.
 */
public record LatencyReportDto(
        boolean ran,
        boolean running,
        boolean ok,
        String symbol,
        int warmup,
        int iterations,
        long measuredAtMillis,
        long totalElapsedNanos,
        String fault,
        List<PathReportDto> paths
) {
    public static LatencyReportDto of(LatencyReport report, boolean running) {
        List<PathReportDto> paths = new ArrayList<>(report.paths().size());
        for (PathReport path : report.paths()) {
            paths.add(path(path));
        }
        return new LatencyReportDto(
                report.ran(),
                running,
                report.ok(),
                report.symbol(),
                report.warmup(),
                report.iterations(),
                report.measuredAtMillis(),
                report.totalElapsedNanos(),
                report.fault(),
                List.copyOf(paths)
        );
    }

    private static PathReportDto path(PathReport path) {
        List<LatencyBucketDto> buckets = new ArrayList<>(path.buckets().size());
        for (LatencyBucket bucket : path.buckets()) {
            buckets.add(new LatencyBucketDto(bucket.lowerNanos(), bucket.upperNanos(), bucket.count()));
        }
        return new PathReportDto(
                path.kind().name(),
                path.samples(),
                path.elapsedNanos(),
                path.throughput(),
                path.minNanos(),
                path.maxNanos(),
                path.meanNanos(),
                path.p50Nanos(),
                path.p90Nanos(),
                path.p99Nanos(),
                path.p999Nanos(),
                path.fills(),
                path.failures(),
                path.ok(),
                path.fault(),
                List.copyOf(buckets)
        );
    }
}
