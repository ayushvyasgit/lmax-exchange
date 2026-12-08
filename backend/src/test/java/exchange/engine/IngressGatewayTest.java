package exchange.engine;

import exchange.domain.DepthLevel;
import exchange.domain.NewOrder;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.domain.Trade;
import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.ingress.IngressStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class IngressGatewayTest {
    @Test
    void theRingAgreesWithADirectEngine() {
        MatchingEngine direct = MatchingEngine.withDefaults();
        MatchingEngine behind = MatchingEngine.withDefaults();
        List<NewOrder> commands = List.of(
                order(Side.BUY, "100.00", 2, "b1"),
                order(Side.SELL, "100.00", 1, "s1"),
                order(Side.SELL, "101.00", 3, "s2")
        );
        try (EngineGateway gateway = new EngineGateway(behind, 8, List.of())) {
            for (NewOrder command : commands) {
                MatchResult left = direct.submit(command);
                MatchResult right = gateway.submit(command);
                assertEquals(left.order().id(), right.order().id());
                assertEquals(left.order().status(), right.order().status());
                assertEquals(left.order().leavesQuantity(), right.order().leavesQuantity());
                assertEquals(left.trades().size(), right.trades().size());
                for (int index = 0; index < left.trades().size(); index++) {
                    Trade a = left.trades().get(index);
                    Trade b = right.trades().get(index);
                    assertEquals(a.tradeId(), b.tradeId());
                    assertEquals(a.priceTicks(), b.priceTicks());
                    assertEquals(a.quantity(), b.quantity());
                }
            }
            long directQty = direct.depth("BTC-USD", 5).asks().stream().mapToLong(DepthLevel::quantity).sum();
            long gatedQty = gateway.execute(engine -> engine.depth("BTC-USD", 5).asks().stream()
                    .mapToLong(DepthLevel::quantity)
                    .sum());
            assertEquals(directQty, gatedQty);
            IngressStatus status = awaitStatus(gateway, seen -> seen.behind() == 0 && seen.entered() == commands.size());
            assertEquals("ENTER", status.lastKind());
            assertEquals("BTC-USD", status.lastSymbol());
            assertEquals("NEW", status.lastStatus());
            assertTrue(status.running());
            assertEquals("blocking", status.waitStrategy());
            assertEquals(8, status.capacity());
            assertEquals(8, status.occupancy().length());
            assertEquals(status.capacity(), status.free() + status.behind());
        }
    }

    @Test
    void wrappedSlotsKeepTheMatchThatBelongsToThatClaim() {
        try (EngineGateway gateway = new EngineGateway(MatchingEngine.withDefaults(), 4, List.of())) {
            for (int index = 0; index < 10; index++) {
                MatchResult result = gateway.submit(order(Side.BUY, "100.00", 1, "wrap-" + index));
                assertEquals(index + 1L, result.order().id());
                assertEquals(OrderStatus.NEW, result.order().status());
            }
            long quantity = gateway.execute(engine -> engine.depth("BTC-USD", 5).bids().stream()
                    .mapToLong(DepthLevel::quantity)
                    .sum());
            assertEquals(10L, quantity);
            MatchResult cancelled = gateway.cancel(3);
            assertEquals(OrderStatus.CANCELLED, cancelled.order().status());
            IngressStatus status = awaitStatus(gateway, seen -> seen.behind() == 0 && seen.cancelled() == 1);
            assertEquals("CANCEL", status.lastKind());
            assertEquals(3L, status.lastOrderId());
            assertEquals("CANCELLED", status.lastStatus());
        }
    }

    @Test
    void aStageInFrontOfTheMatchCanRejectBeforeTheBookChanges() {
        IngressHandler halt = (event, sequence) -> {
            if (event.kind() == IngressEvent.Kind.ENTER) {
                throw new IllegalStateException("halted before the match");
            }
        };
        try (EngineGateway gateway = new EngineGateway(MatchingEngine.withDefaults(), 8, List.of(halt))) {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> gateway.submit(order(Side.BUY, "100.00", 1, "halted")));
            assertEquals("halted before the match", error.getMessage());
            long bids = gateway.execute(engine -> engine.depth("BTC-USD", 5).bids().size());
            assertEquals(0L, bids);
            IngressStatus status = awaitStatus(gateway, seen -> seen.failed() == 1);
            assertEquals("ERROR", status.lastStatus());
            assertEquals(1L, status.entered());
        }
    }

    @Test
    void duplicateClientOrderIdsStillSurfaceAsMatchingExceptions() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.submit(order(Side.BUY, "100.00", 1, "same"));
            MatchingException error = assertThrows(MatchingException.class,
                    () -> gateway.submit(order(Side.BUY, "100.00", 1, "same")));
            assertEquals(MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID, error.code());
            assertThrows(IllegalStateException.class, () -> {
                gateway.close();
                gateway.submit(order(Side.SELL, "101.00", 1, "after-close"));
            });
        }
    }

    @Test
    @Timeout(10)
    void aFullRingParksProducersUntilTheConsumerMoves() throws Exception {
        CountDownLatch inHandler = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        IngressHandler holdFirst = (event, sequence) -> {
            if (event.kind() != IngressEvent.Kind.ENTER) {
                return;
            }
            inHandler.countDown();
            try {
                if (!release.await(3, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("release timed out");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", interrupted);
            }
        };
        try (EngineGateway gateway = new EngineGateway(MatchingEngine.withDefaults(), 2, List.of(holdFirst))) {
            ExecutorService pool = Executors.newFixedThreadPool(3);
            Future<MatchResult> first = pool.submit(() -> gateway.submit(order(Side.BUY, "100.00", 1, "q1")));
            assertTrue(inHandler.await(2, TimeUnit.SECONDS));
            Future<MatchResult> second = pool.submit(() -> gateway.submit(order(Side.BUY, "100.00", 1, "q2")));
            IngressStatus queued = awaitStatus(gateway, seen -> seen.publishedCursor() >= 1 && seen.occupancy().equals("##"));
            assertEquals(2, queued.capacity());
            assertTrue(queued.behind() >= 1);
            Future<MatchResult> third = pool.submit(() -> gateway.submit(order(Side.BUY, "100.00", 1, "q3")));
            IngressStatus blocked = awaitStatus(gateway, seen -> seen.backpressure() > 0);
            assertFalse(third.isDone());
            assertTrue(blocked.backpressure() > 0);
            release.countDown();
            assertEquals(1L, first.get(3, TimeUnit.SECONDS).order().id());
            assertEquals(2L, second.get(3, TimeUnit.SECONDS).order().id());
            assertEquals(3L, third.get(3, TimeUnit.SECONDS).order().id());
            pool.shutdown();
            long quantity = gateway.execute(engine -> engine.depth("BTC-USD", 5).bids().stream()
                    .mapToLong(DepthLevel::quantity)
                    .sum());
            assertEquals(3L, quantity);
        }
    }

    private static IngressStatus awaitStatus(EngineGateway gateway, Predicate<IngressStatus> predicate) {
        long deadline = System.nanoTime() + 2_000_000_000L;
        IngressStatus latest = gateway.status();
        while (!predicate.test(latest)) {
            if (System.nanoTime() > deadline) {
                fail("ring status did not arrive: " + latest);
            }
            Thread.onSpinWait();
            latest = gateway.status();
        }
        return latest;
    }

    private static NewOrder order(Side side, String price, long quantity, String clientOrderId) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, 2),
                quantity,
                clientOrderId
        );
    }
}
