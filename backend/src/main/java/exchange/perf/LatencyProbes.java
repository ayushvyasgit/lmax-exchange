package exchange.perf;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Holds the latest latency report and runs at most one probe. The probe thread
 * is not the business-logic thread. {@link #latest()} does not enter the live
 * ring, and the probe does not either: it builds a private gateway.
 */
public final class LatencyProbes {
    private final Runner runner;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile LatencyReport last = LatencyReport.empty();

    public LatencyProbes() {
        this(PathProbe::measure);
    }

    public LatencyProbes(Runner runner) {
        this.runner = Objects.requireNonNull(runner, "runner");
    }

    public boolean running() {
        return running.get();
    }

    /** The last finished report, or an empty one. This does not start a probe. */
    public LatencyReport latest() {
        return last;
    }

    /**
     * Starts a probe and returns. A second call while that probe is still
     * inside {@link Runner#measure(ProbePlan)} throws {@link ProbeBusyException}.
     * The published report is replaced only when the probe returns.
     */
    public void start(ProbePlan plan) {
        Objects.requireNonNull(plan, "plan");
        if (!running.compareAndSet(false, true)) {
            throw new ProbeBusyException();
        }
        Thread thread = new Thread(() -> {
            try {
                last = runner.measure(plan);
            } catch (RuntimeException ex) {
                String message = ex.getMessage();
                last = LatencyReport.failed(plan, message == null || message.isBlank() ? ex.getClass().getSimpleName() : message);
            } finally {
                running.set(false);
            }
        }, "latency-probe");
        thread.setDaemon(true);
        try {
            thread.start();
        } catch (RuntimeException ex) {
            running.set(false);
            throw ex;
        }
    }

    @FunctionalInterface
    public interface Runner {
        LatencyReport measure(ProbePlan plan);
    }
}
