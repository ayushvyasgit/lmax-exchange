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
 * One-level take against a resting sell. This is a harness, not a published number:
 * run it with {@code ./gradlew jmh} on a quiet machine before writing a latency report.
 * The resting quantity is large so a short run does not exhaust the level.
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
