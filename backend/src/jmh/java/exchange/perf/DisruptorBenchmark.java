package exchange.perf;

import exchange.domain.DepthSnapshot;
import exchange.domain.OrderValidator;
import exchange.engine.EngineGateway;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.output.OutputDisruptor;
import exchange.output.OutputHandler;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import java.util.concurrent.TimeUnit;

/**
 * Sample time, in nanoseconds, for the input-ring paths the probe reports.
 * Each trial builds a private gateway. The direct match stays in
 * {@link MatchingBenchmark}. A take and a read share one planted offer.
 * A rest leaves the bid on the book for the rest of that trial, so the level
 * gets deeper as the measurement runs. A cancel rests a fresh bid in the
 * invocation setup, which is not part of the timed sample, and then cancels it.
 * <p>
 * Book changes are copied onto an output ring before the caller returns.
 * The handler returns immediately, so the sample includes that publish and
 * not a JSON encode. CI does not run this class. {@code ./gradlew jmh} does.
 */
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(1)
public class DisruptorBenchmark {
    @State(Scope.Benchmark)
    public static class Ring {
        private EngineGateway gateway;
        private OutputDisruptor output;

        @Setup(Level.Trial)
        public void start() {
            MatchingEngine engine = MatchingEngine.withDefaults();
            output = new OutputDisruptor(OutputHandler.NONE);
            engine.setMarketListener(output);
            gateway = new EngineGateway(engine);
            ProbeWorkload.plantOffer(gateway, ProbeWorkload.SYMBOL, OrderValidator.MAX_QUANTITY);
        }

        @TearDown(Level.Trial)
        public void stop() {
            try {
                if (gateway != null) {
                    gateway.close();
                }
            } finally {
                if (output != null) {
                    output.close();
                }
            }
        }
    }

    /**
     * The id cancelled by {@link #cancel}. Planting it is invocation setup,
     * so the timed method is only the cancel.
     */
    @State(Scope.Thread)
    public static class CancelTarget {
        private long orderId;

        @Setup(Level.Invocation)
        public void rest(Ring ring) {
            orderId = ProbeWorkload.restBid(ring.gateway, ProbeWorkload.SYMBOL).order().id();
        }
    }

    @Benchmark
    public MatchResult take(Ring ring) {
        return ProbeWorkload.lift(ring.gateway, ProbeWorkload.SYMBOL);
    }

    @Benchmark
    public MatchResult rest(Ring ring) {
        return ProbeWorkload.restBid(ring.gateway, ProbeWorkload.SYMBOL);
    }

    @Benchmark
    public DepthSnapshot read(Ring ring) {
        return ProbeWorkload.read(ring.gateway, ProbeWorkload.SYMBOL);
    }

    @Benchmark
    public MatchResult cancel(Ring ring, CancelTarget target) {
        return ProbeWorkload.cancel(ring.gateway, target.orderId);
    }
}
