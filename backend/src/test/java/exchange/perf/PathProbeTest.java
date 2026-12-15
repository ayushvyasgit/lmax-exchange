package exchange.perf;

import exchange.domain.NewOrder;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.EngineGateway;
import exchange.engine.MatchingException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathProbeTest {
    @Test
    void fivePathsAgreeAndStayInsideTheirSamples() {
        LatencyReport report = PathProbe.measure(new ProbePlan("btc-usd", 2, 8));

        assertTrue(report.ran());
        assertTrue(report.ok(), report.fault());
        assertEquals("BTC-USD", report.symbol());
        assertEquals(2, report.warmup());
        assertEquals(8, report.iterations());
        assertTrue(report.measuredAtMillis() > 0);
        assertTrue(report.totalElapsedNanos() > 0);
        assertEquals(5, report.paths().size());

        assertPath(report, PathKind.MATCH, 8);
        assertPath(report, PathKind.READ, 0);
        assertPath(report, PathKind.REST, 0);
        assertPath(report, PathKind.TAKE, 8);
        assertPath(report, PathKind.CANCEL, 0);

        assertTrue(report.totalElapsedNanos() >= report.path(PathKind.TAKE).elapsedNanos());
        assertTrue(report.totalElapsedNanos() >= report.path(PathKind.MATCH).elapsedNanos());
    }

    @Test
    void goldUsesTheSameOnTickPrices() {
        LatencyReport report = PathProbe.measure(new ProbePlan("XAU-USD", 1, 4));
        assertTrue(report.ok(), report.fault());
        assertEquals("XAU-USD", report.symbol());
        assertEquals(4, report.path(PathKind.TAKE).fills());
        assertEquals(0, report.path(PathKind.REST).fills());
        assertTrue(report.path(PathKind.READ).buckets().get(0).count() > 0);
    }

    @Test
    void theProbeDoesNotEnterALiveGateway() {
        EngineGateway live = EngineGateway.create();
        try {
            live.submit(new NewOrder(
                    "ETH-USD",
                    Side.BUY,
                    OrderType.LIMIT,
                    TimeInForce.GTC,
                    350_000L,
                    2,
                    "kept",
                    "DESK"
            ));
            long applied = live.status().applied();
            long appended = live.journalSnapshot().appended();
            LatencyReport report = PathProbe.measure(new ProbePlan("BTC-USD", 1, 4));
            assertTrue(report.ok(), report.fault());
            assertEquals(applied, live.status().applied());
            assertEquals(appended, live.journalSnapshot().appended());
            int working = live.execute(engine -> engine.orders("ETH-USD", true).size());
            OrderStatus status = live.execute(engine -> engine.orders("ETH-USD", true).get(0).status());
            assertEquals(1, working);
            assertEquals(OrderStatus.NEW, status);
        } finally {
            live.close();
        }
    }

    @Test
    void anUnknownSymbolIsRejectedBeforeAGatewayStarts() {
        MatchingException ex = assertThrows(
                MatchingException.class,
                () -> PathProbe.measure(new ProbePlan("DOGE-USD", 0, 1))
        );
        assertEquals(MatchingException.Code.UNKNOWN_INSTRUMENT, ex.code());
    }

    @Test
    void thePlanRejectsAnEmptySymbolAndACountPastTheCap() {
        assertThrows(IllegalArgumentException.class, () -> new ProbePlan("  ", 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new ProbePlan("BTC-USD", -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new ProbePlan("BTC-USD", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ProbePlan("BTC-USD", ProbePlan.MAX_WARMUP + 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new ProbePlan("BTC-USD", 0, ProbePlan.MAX_ITERATIONS + 1));
        ProbePlan defaults = ProbePlan.defaults();
        assertEquals("BTC-USD", defaults.symbol());
        assertEquals(ProbePlan.DEFAULT_WARMUP, defaults.warmup());
        assertEquals(ProbePlan.DEFAULT_ITERATIONS, defaults.iterations());
        assertFalse(LatencyReport.empty().ran());
        assertTrue(LatencyReport.empty().paths().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> LatencyReport.empty().path(PathKind.TAKE));
    }

    private static void assertPath(LatencyReport report, PathKind kind, int fills) {
        PathReport path = report.path(kind);
        assertEquals(kind, path.kind());
        assertEquals(report.iterations(), path.samples());
        assertEquals(fills, path.fills());
        assertEquals(0, path.failures());
        assertTrue(path.ok());
        assertEquals(null, path.fault());
        assertTrue(path.elapsedNanos() > 0);
        assertTrue(path.throughput() > 0);
        assertTrue(path.minNanos() <= path.p50Nanos());
        assertTrue(path.p50Nanos() <= path.p90Nanos());
        assertTrue(path.p90Nanos() <= path.p99Nanos());
        assertTrue(path.p99Nanos() <= path.p999Nanos());
        assertTrue(path.p999Nanos() <= path.maxNanos());
        assertTrue(path.meanNanos() >= path.minNanos());
        assertTrue(path.meanNanos() <= path.maxNanos());
        assertFalse(path.buckets().isEmpty());
        long counted = 0;
        long previous = -1;
        for (LatencyBucket bucket : path.buckets()) {
            counted += bucket.count();
            assertTrue(bucket.lowerNanos() >= previous);
            previous = bucket.lowerNanos();
        }
        assertEquals(path.samples(), counted);
    }
}
