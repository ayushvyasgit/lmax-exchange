package exchange.engine;

import exchange.domain.DepthLevel;
import exchange.domain.NewOrder;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EngineGatewayTest {
    @Test
    void commandsOverlapOnTheCallerSideAndNotInsideTheBook() throws Exception {
        try (EngineGateway gateway = EngineGateway.create()) {
            int threads = 12;
            CyclicBarrier barrier = new CyclicBarrier(threads);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            AtomicInteger inFlight = new AtomicInteger();
            AtomicInteger maxInFlight = new AtomicInteger();
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await();
                    return gateway.execute(engine -> {
                        int now = inFlight.incrementAndGet();
                        maxInFlight.accumulateAndGet(now, Math::max);
                        try {
                            Thread.sleep(15);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                        inFlight.decrementAndGet();
                        return engine.instruments().size();
                    });
                }));
            }
            for (Future<Integer> future : futures) {
                assertEquals(3, future.get());
            }
            pool.shutdown();
            assertEquals(1, maxInFlight.get());
        }
    }

    @Test
    void concurrentBidsLandAsOneConsistentBook() throws Exception {
        try (EngineGateway gateway = EngineGateway.create()) {
            int threads = 20;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            List<Future<MatchResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> gateway.execute(engine -> engine.submit(new NewOrder(
                        "BTC-USD",
                        Side.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        Price.parse("100.00", 2),
                        1,
                        "bid-" + index
                )))));
            }
            for (Future<MatchResult> future : futures) {
                assertEquals(OrderStatus.NEW, future.get().order().status());
            }
            long quantity = gateway.execute(engine -> engine.depth("BTC-USD", 5).bids().stream()
                    .mapToLong(DepthLevel::quantity)
                    .sum());
            assertEquals(threads, quantity);
            pool.shutdown();
        }
    }

    @Test
    void engineFailuresPropagateToTheCaller() {
        try (EngineGateway gateway = EngineGateway.create()) {
            MatchingException error = assertThrows(MatchingException.class,
                    () -> gateway.execute(engine -> engine.cancel(42)));
            assertEquals(MatchingException.Code.UNKNOWN_ORDER, error.code());
        }
    }
}
