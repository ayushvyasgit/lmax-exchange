package exchange.perf;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.OrderValidator;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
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
import org.openjdk.jmh.annotations.Warmup;

import java.util.concurrent.TimeUnit;

/**
 * One-level take against a resting sell. {@code liftOne} reports throughput.
 * {@code liftOneSample} reports the latency distribution in nanoseconds.
 * The screen's number comes from {@link PathProbe}, which uses the same take.
 * The resting quantity is large so a short run does not exhaust the level.
 * Run both with {@code ./gradlew jmh} on a quiet machine. CI does not.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class MatchingBenchmark {
    private static final long PRICE = 6_500_000L;

    private MatchingEngine engine;

    @Setup(Level.Trial)
    public void restASell() {
        engine = MatchingEngine.withDefaults();
        engine.submit(new NewOrder(
                "BTC-USD",
                Side.SELL,
                OrderType.LIMIT,
                TimeInForce.GTC,
                PRICE,
                OrderValidator.MAX_QUANTITY,
                "bench-maker"
        ));
    }

    @Benchmark
    public MatchResult liftOne() {
        return lift();
    }

    /** Sample time, in nanoseconds, for the same take. */
    @Benchmark
    @BenchmarkMode(Mode.SampleTime)
    @OutputTimeUnit(TimeUnit.NANOSECONDS)
    public MatchResult liftOneSample() {
        return lift();
    }

    private MatchResult lift() {
        return engine.submit(new NewOrder(
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.IOC,
                PRICE,
                1,
                null
        ));
    }
}
