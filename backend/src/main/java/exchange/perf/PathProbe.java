package exchange.perf;

import exchange.domain.DepthLevel;
import exchange.domain.DepthSnapshot;
import exchange.domain.InstrumentRegistry;
import exchange.domain.OrderStatus;
import exchange.engine.EngineGateway;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import exchange.output.OutputDisruptor;
import exchange.output.OutputHandler;

import java.util.List;
import java.util.Objects;

/**
 * Times five paths on a private engine and a private gateway. The live book
 * is not passed in and is not updated. Clocks are read on the probe thread,
 * around the call, after the business-logic thread has published the result.
 * The matching rules still do not read a clock.
 * <p>
 * The gateway's engine publishes each book change onto an output ring before
 * it releases the caller. The output processor encodes that copy on its own
 * thread, and that encode is not part of the sample. A read does not reach
 * the journal, the replica, or the output ring.
 */
public final class PathProbe {
    private PathProbe() {
    }

    public static LatencyReport measure(ProbePlan plan) {
        Objects.requireNonNull(plan, "plan");
        if (InstrumentRegistry.defaults().find(plan.symbol()).isEmpty()) {
            throw new MatchingException(
                    MatchingException.Code.UNKNOWN_INSTRUMENT,
                    "unknown symbol " + plan.symbol()
            );
        }
        long started = System.nanoTime();
        MatchingEngine direct = MatchingEngine.withDefaults();
        MatchingEngine engine = MatchingEngine.withDefaults();
        OutputDisruptor output = new OutputDisruptor(OutputHandler.NONE);
        engine.setMarketListener(output);
        EngineGateway gateway = new EngineGateway(engine);
        try {
            return run(plan, direct, gateway, started);
        } finally {
            gateway.close();
            output.close();
        }
    }

    private static LatencyReport run(ProbePlan plan, MatchingEngine direct, EngineGateway gateway, long started) {
        int span = plan.warmup() + plan.iterations();
        String symbol = ProbeWorkload.plantOffer(direct, plan.symbol(), span).order().symbol();
        ProbeWorkload.plantOffer(gateway, symbol, span);
        String warmupFault = warm(plan, direct, gateway, symbol);
        if (warmupFault != null) {
            return LatencyReport.failed(plan, warmupFault, System.nanoTime() - started);
        }
        long[] cancelIds = plantCancels(gateway, symbol, plan.iterations());
        PathReport match = timeMatch(direct, symbol, plan.iterations());
        PathReport read = timeRead(gateway, symbol, plan.iterations());
        PathReport rest = timeRest(gateway, symbol, plan.iterations());
        PathReport take = timeTake(gateway, symbol, plan.iterations());
        PathReport cancel = timeCancel(gateway, cancelIds);
        List<PathReport> paths = List.of(match, read, rest, take, cancel);
        String fault = null;
        boolean ok = true;
        for (PathReport path : paths) {
            if (!path.ok() && fault == null) {
                fault = path.kind() + ": " + (path.fault() == null ? "failed" : path.fault());
                ok = false;
            } else if (!path.ok()) {
                ok = false;
            }
        }
        return new LatencyReport(
                true,
                ok,
                symbol,
                plan.warmup(),
                plan.iterations(),
                System.currentTimeMillis(),
                System.nanoTime() - started,
                fault,
                paths
        );
    }

    private static String warm(ProbePlan plan, MatchingEngine direct, EngineGateway gateway, String symbol) {
        for (int i = 0; i < plan.warmup(); i++) {
            String fault = expectFill(ProbeWorkload.lift(direct, symbol));
            if (fault != null) {
                return "warmup match: " + fault;
            }
            fault = expectRead(ProbeWorkload.read(gateway, symbol), symbol);
            if (fault != null) {
                return "warmup read: " + fault;
            }
            MatchResult rested = ProbeWorkload.restBid(gateway, symbol);
            fault = expectRest(rested);
            if (fault != null) {
                return "warmup rest: " + fault;
            }
            fault = expectCancel(ProbeWorkload.cancel(gateway, rested.order().id()));
            if (fault != null) {
                return "warmup cancel: " + fault;
            }
            fault = expectFill(ProbeWorkload.lift(gateway, symbol));
            if (fault != null) {
                return "warmup take: " + fault;
            }
        }
        return null;
    }

    private static long[] plantCancels(EngineGateway gateway, String symbol, int count) {
        long[] ids = new long[count];
        for (int i = 0; i < count; i++) {
            MatchResult rested = ProbeWorkload.restBid(gateway, symbol);
            String fault = expectRest(rested);
            if (fault != null) {
                throw new IllegalStateException("cancel setup: " + fault);
            }
            ids[i] = rested.order().id();
        }
        return ids;
    }

    private static PathReport timeMatch(MatchingEngine engine, String symbol, int iterations) {
        Tally tally = new Tally(PathKind.MATCH);
        long started = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            long t0 = System.nanoTime();
            MatchResult result = ProbeWorkload.lift(engine, symbol);
            tally.sample(elapsed(t0), result, expectFill(result));
        }
        tally.elapsedNanos = System.nanoTime() - started;
        return tally.finish();
    }

    private static PathReport timeRead(EngineGateway gateway, String symbol, int iterations) {
        Tally tally = new Tally(PathKind.READ);
        long started = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            long t0 = System.nanoTime();
            DepthSnapshot depth = ProbeWorkload.read(gateway, symbol);
            tally.sample(elapsed(t0), null, expectRead(depth, symbol));
        }
        tally.elapsedNanos = System.nanoTime() - started;
        return tally.finish();
    }

    private static PathReport timeRest(EngineGateway gateway, String symbol, int iterations) {
        Tally tally = new Tally(PathKind.REST);
        long started = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            long t0 = System.nanoTime();
            MatchResult result = ProbeWorkload.restBid(gateway, symbol);
            tally.sample(elapsed(t0), result, expectRest(result));
        }
        tally.elapsedNanos = System.nanoTime() - started;
        return tally.finish();
    }

    private static PathReport timeTake(EngineGateway gateway, String symbol, int iterations) {
        Tally tally = new Tally(PathKind.TAKE);
        long started = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            long t0 = System.nanoTime();
            MatchResult result = ProbeWorkload.lift(gateway, symbol);
            tally.sample(elapsed(t0), result, expectFill(result));
        }
        tally.elapsedNanos = System.nanoTime() - started;
        return tally.finish();
    }

    private static PathReport timeCancel(EngineGateway gateway, long[] orderIds) {
        Tally tally = new Tally(PathKind.CANCEL);
        long started = System.nanoTime();
        for (long orderId : orderIds) {
            long t0 = System.nanoTime();
            MatchResult result = ProbeWorkload.cancel(gateway, orderId);
            tally.sample(elapsed(t0), result, expectCancel(result));
        }
        tally.elapsedNanos = System.nanoTime() - started;
        return tally.finish();
    }

    private static long elapsed(long started) {
        long dt = System.nanoTime() - started;
        return dt < 0 ? 0 : dt;
    }

    private static String expectFill(MatchResult result) {
        if (result.rejected()) {
            return "rejected " + result.order().rejectReason();
        }
        if (result.trades().size() != 1 || result.order().executedQuantity() != 1) {
            return "expected one fill";
        }
        if (result.order().status() != OrderStatus.FILLED) {
            return "expected a filled order";
        }
        return null;
    }

    private static String expectRest(MatchResult result) {
        if (result.rejected()) {
            return "rejected " + result.order().rejectReason();
        }
        if (result.order().status() != OrderStatus.NEW || result.order().executedQuantity() != 0 || !result.trades().isEmpty()) {
            return "expected a resting order";
        }
        return null;
    }

    private static String expectCancel(MatchResult result) {
        if (result.order().status() != OrderStatus.CANCELLED) {
            return "expected a cancelled order";
        }
        if (result.order().executedQuantity() != 0 || !result.trades().isEmpty()) {
            return "cancel traded";
        }
        return null;
    }

    private static String expectRead(DepthSnapshot depth, String symbol) {
        if (depth == null || !symbol.equals(depth.symbol())) {
            return "depth was for another symbol";
        }
        if (depth.asks().isEmpty()) {
            return "the offer was missing";
        }
        DepthLevel best = depth.asks().get(0);
        if (best.priceTicks() != ProbeWorkload.OFFER_TICKS || best.quantity() <= 0) {
            return "the offer was not at " + ProbeWorkload.OFFER_TICKS;
        }
        return null;
    }

    private static final class Tally {
        private final PathKind kind;
        private final LatencyHistogram histogram = new LatencyHistogram();
        private long elapsedNanos;
        private int fills;
        private int failures;
        private String fault;

        private Tally(PathKind kind) {
            this.kind = kind;
        }

        private void sample(long nanos, MatchResult result, String problem) {
            histogram.record(nanos);
            if (result != null && result.order().executedQuantity() > 0) {
                fills += (int) Math.min(Integer.MAX_VALUE, result.order().executedQuantity());
            }
            if (problem != null) {
                failures++;
                if (fault == null) {
                    fault = problem;
                }
            }
        }

        private PathReport finish() {
            return PathReport.of(kind, histogram, elapsedNanos, fills, failures, fault);
        }
    }
}
