package exchange.perf;

import java.util.List;
import java.util.Objects;

/**
 * The last probe. {@code ran} is false until a probe has finished.
 * {@code measuredAtMillis} is the wall clock when the probe returned, taken
 * outside the matching engine. An empty report is what a process serves
 * before the first run.
 */
public record LatencyReport(
        boolean ran,
        boolean ok,
        String symbol,
        int warmup,
        int iterations,
        long measuredAtMillis,
        long totalElapsedNanos,
        String fault,
        List<PathReport> paths
) {
    public LatencyReport {
        if (symbol == null) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (warmup < 0 || iterations < 0 || measuredAtMillis < 0 || totalElapsedNanos < 0) {
            throw new IllegalArgumentException("report counts must be non-negative");
        }
        paths = List.copyOf(Objects.requireNonNull(paths, "paths"));
    }

    public static LatencyReport empty() {
        return new LatencyReport(false, false, "", 0, 0, 0, 0, null, List.of());
    }

    public static LatencyReport failed(ProbePlan plan, String fault) {
        return failed(plan, fault, 0);
    }

    public static LatencyReport failed(ProbePlan plan, String fault, long elapsedNanos) {
        Objects.requireNonNull(plan, "plan");
        String reason = fault == null || fault.isBlank() ? "probe failed" : fault;
        return new LatencyReport(
                true,
                false,
                plan.symbol(),
                plan.warmup(),
                plan.iterations(),
                System.currentTimeMillis(),
                Math.max(0, elapsedNanos),
                reason,
                List.of()
        );
    }

    public PathReport path(PathKind kind) {
        for (PathReport path : paths) {
            if (path.kind() == kind) {
                return path;
            }
        }
        throw new IllegalArgumentException("no " + kind + " path");
    }
}
