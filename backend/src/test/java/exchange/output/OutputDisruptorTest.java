package exchange.output;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.EngineGateway;
import exchange.engine.MatchingEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutputDisruptorTest {
    @Test
    @Timeout(5)
    void anIdleRingReportsCursorsWithoutAPublication() {
        OutputDisruptor output = new OutputDisruptor(OutputHandler.NONE, 8);
        try {
            OutputStatus status = output.status();
            assertTrue(status.running());
            assertEquals("blocking", status.waitStrategy());
            assertEquals(8, status.capacity());
            assertEquals(8, status.occupancy().length());
            assertEquals("........", status.occupancy());
            assertEquals(-1L, status.claimCursor());
            assertEquals(-1L, status.publishedCursor());
            assertEquals(-1L, status.consumerSequence());
            assertEquals(0L, status.behind());
            assertEquals(8L, status.free());
            assertEquals(0L, status.markets());
            assertEquals(0L, status.snapshots());
            assertEquals(0L, status.messages());
            assertEquals("NONE", status.lastKind());
            assertEquals("", status.lastSymbol());
        } finally {
            output.close();
        }
    }

    @Test
    @Timeout(5)
    void publicationsStayInOrderAndTheFillCarriesTheMark() {
        List<String> kinds = new CopyOnWriteArrayList<>();
        List<MarketPublication> markets = new CopyOnWriteArrayList<>();
        OutputDisruptor output = new OutputDisruptor(event -> {
            kinds.add(event.kind().name());
            if (event.kind() == OutputEvent.Kind.MARKET) {
                markets.add(event.market());
            }
            if (event.kind() == OutputEvent.Kind.SNAPSHOT) {
                assertEquals(9L, event.sessionId());
                assertEquals("TAKER", event.snapshot().account());
            }
            return 1;
        }, 16);
        try {
            MatchingEngine engine = MatchingEngine.withDefaults();
            engine.setMarketListener(output);
            output.publishSnapshot(new SnapshotPublication(
                    9L,
                    engine.requireInstrument("BTC-USD"),
                    "TAKER",
                    5,
                    engine.depth("BTC-USD", 5),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()
            ));
            engine.submit(order(Side.SELL, 2, "maker", "DESK"));
            engine.submit(order(Side.BUY, 2, "taker", "TAKER"));
            output.publishUnsubscribe(9L);
            output.awaitIdle(2, TimeUnit.SECONDS);

            assertEquals(List.of("SNAPSHOT", "MARKET", "MARKET", "UNSUBSCRIBE"), kinds);
            assertEquals(2, markets.size());
            assertTrue(markets.get(0).positions().isEmpty());
            assertEquals(0, markets.get(0).trades().size());
            assertFalse(markets.get(0).reports().isEmpty());
            assertEquals(1, markets.get(1).trades().size());
            assertEquals(10_000L, markets.get(1).trades().get(0).priceTicks());

            QuotedPosition taker = markets.get(1).positions().stream()
                    .filter(quoted -> "TAKER".equals(quoted.position().accountId()))
                    .findFirst()
                    .orElseThrow();
            assertEquals(2L, taker.position().netQuantity());
            assertEquals(10_000L, taker.markTicks());
            assertEquals("BTC-USD", taker.instrument().symbol());
            QuotedPosition desk = markets.get(1).positions().stream()
                    .filter(quoted -> "DESK".equals(quoted.position().accountId()))
                    .findFirst()
                    .orElseThrow();
            assertEquals(-2L, desk.position().netQuantity());
            assertEquals(10_000L, desk.markTicks());

            OutputStatus status = output.status();
            assertEquals(2L, status.markets());
            assertEquals(1L, status.snapshots());
            assertEquals(1L, status.unsubscribes());
            assertEquals(4L, status.messages());
            assertEquals(4L, status.processed());
            assertEquals(0L, status.faults());
            assertEquals("UNSUBSCRIBE", status.lastKind());
            assertEquals("", status.lastSymbol());
            assertEquals(0L, status.behind());
            assertTrue(status.running());
        } finally {
            output.close();
        }
    }

    @Test
    @Timeout(5)
    void aMarshallingFaultDoesNotDropTheNextPublication() {
        AtomicInteger attempts = new AtomicInteger();
        OutputDisruptor output = new OutputDisruptor(event -> {
            if (attempts.incrementAndGet() == 1) {
                throw new IllegalStateException("encode failed");
            }
            return 3;
        }, 8);
        try {
            MatchingEngine engine = MatchingEngine.withDefaults();
            engine.setMarketListener(output);
            engine.submit(order(Side.BUY, 1, "one", "DESK"));
            engine.submit(order(Side.SELL, 1, "two", "DESK"));
            output.awaitIdle(2, TimeUnit.SECONDS);
            OutputStatus status = output.status();
            assertEquals(2L, status.markets());
            assertEquals(2L, status.processed());
            assertEquals(1L, status.faults());
            assertEquals(3L, status.messages());
            assertEquals(2, attempts.get());
            assertEquals("MARKET", status.lastKind());
            assertEquals("BTC-USD", status.lastSymbol());
            assertTrue(status.lastEngineSequence() > 0L);
        } finally {
            output.close();
        }
    }

    @Test
    @Timeout(5)
    void theBookReturnsBeforeTheMarshallerFinishes() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        OutputDisruptor output = new OutputDisruptor(event -> {
            thread.set(Thread.currentThread().getName());
            entered.countDown();
            await(release);
            return 1;
        }, 8);
        MatchingEngine engine = MatchingEngine.withDefaults();
        engine.setMarketListener(output);
        EngineGateway gateway = new EngineGateway(engine);
        try {
            Thread caller = new Thread(() -> gateway.submit(order(Side.BUY, 1, "gate", "DESK")), "order-caller");
            caller.start();
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            caller.join(1_000);
            assertFalse(caller.isAlive());
            assertEquals("output-processor", thread.get());
            assertEquals(1L, output.status().markets());
            assertEquals(0L, output.status().processed());
        } finally {
            release.countDown();
            gateway.close();
            output.awaitIdle(2, TimeUnit.SECONDS);
            output.close();
        }
    }

    @Test
    @Timeout(5)
    void aFullRingParksThePublisherUntilTheMarshallerMoves() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        OutputDisruptor output = new OutputDisruptor(event -> {
            await(release);
            return 0;
        }, 2);
        Thread publisher = new Thread(() -> {
            MatchingEngine engine = MatchingEngine.withDefaults();
            engine.setMarketListener(output);
            engine.submit(order(Side.BUY, 1, "a", "DESK"));
            engine.submit(order(Side.BUY, 1, "b", "DESK"));
            engine.submit(order(Side.BUY, 1, "c", "DESK"));
        });
        try {
            publisher.start();
            long deadline = System.nanoTime() + 1_000_000_000L;
            while (output.status().backpressure() == 0L && publisher.isAlive() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(output.status().backpressure() > 0L);
            assertTrue(publisher.isAlive());
            assertTrue(output.status().occupancy().indexOf('#') >= 0 || output.status().occupancy().indexOf('+') >= 0);
        } finally {
            release.countDown();
            publisher.join(2_000);
            output.awaitIdle(2, TimeUnit.SECONDS);
            output.close();
        }
        assertFalse(publisher.isAlive());
        assertEquals(3L, output.status().markets());
        assertEquals(3L, output.status().processed());
    }

    @Test
    @Timeout(5)
    void aStrayInterruptDoesNotDropTheNextPublication() {
        AtomicInteger seen = new AtomicInteger();
        OutputDisruptor output = new OutputDisruptor(event -> {
            if (seen.incrementAndGet() == 1) {
                Thread.currentThread().interrupt();
            }
            return 1;
        }, 8);
        try {
            MatchingEngine engine = MatchingEngine.withDefaults();
            engine.setMarketListener(output);
            engine.submit(order(Side.BUY, 1, "first", "DESK"));
            output.awaitIdle(2, TimeUnit.SECONDS);
            engine.submit(order(Side.SELL, 1, "second", "DESK"));
            output.awaitIdle(2, TimeUnit.SECONDS);
            assertEquals(2, seen.get());
            assertEquals(2L, output.status().processed());
            assertEquals(2L, output.status().markets());
            assertTrue(output.status().running());
        } finally {
            output.close();
        }
    }

    @Test
    @Timeout(5)
    void aFastMarshallerDoesNotClearTheSlotBeforeItIsCounted() {
        OutputDisruptor output = new OutputDisruptor(OutputHandler.NONE, 8);
        try {
            MatchingEngine engine = MatchingEngine.withDefaults();
            engine.setMarketListener(output);
            for (int i = 0; i < 200; i++) {
                engine.submit(new NewOrder(
                        "BTC-USD",
                        Side.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        6_400_000L,
                        1,
                        null,
                        "DESK"
                ));
            }
            output.awaitIdle(2, TimeUnit.SECONDS);
            assertEquals(200L, output.status().markets());
            assertEquals(200L, output.status().published());
            assertEquals("MARKET", output.status().lastKind());
            assertEquals("BTC-USD", output.status().lastSymbol());
        } finally {
            output.close();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) {
                throw new IllegalStateException("marshaller was not released");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("marshaller interrupted");
        }
    }

    private static NewOrder order(Side side, long quantity, String clientOrderId, String account) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                10_000L,
                quantity,
                clientOrderId,
                account
        );
    }
}
