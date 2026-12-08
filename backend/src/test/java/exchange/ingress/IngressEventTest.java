package exchange.ingress;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class IngressEventTest {
    @Test
    void thePublisherObservesTheResultWrittenBeforeReady() throws Exception {
        IngressEvent event = new IngressEvent();
        MatchingEngine engine = MatchingEngine.withDefaults();
        NewOrder order = new NewOrder("BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 100L, 1, "c1");
        event.prepare(3);
        event.enter(order);
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<MatchResult> seen = new AtomicReference<>();
        Thread publisher = new Thread(() -> {
            try {
                started.countDown();
                event.awaitReady(() -> false);
                seen.set(event.matchResult());
                event.markTaken();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        publisher.start();
        started.await();
        MatchResult result = engine.submit(order);
        event.storeMatch(result);
        event.markReady();
        publisher.join(2_000);
        assertSame(result, seen.get());
        assertEquals(3L, event.sequence());
        assertEquals(IngressEvent.Kind.ENTER, event.kind());
    }

    @Test
    void aFailureIsWhatThePublisherObserves() throws Exception {
        IngressEvent event = new IngressEvent();
        event.prepare(1);
        event.cancel(4);
        IllegalStateException failure = new IllegalStateException("no");
        Thread consumer = new Thread(() -> {
            event.storeFailure(failure);
            event.markReady();
            event.awaitTaken(() -> false);
        });
        consumer.start();
        event.awaitReady(() -> false);
        assertSame(failure, event.failure());
        assertNull(event.matchResult());
        event.markTaken();
        consumer.join(2_000);
        assertEquals(IngressEvent.Kind.CANCEL, event.kind());
        assertEquals(4L, event.orderId());
    }

    @Test
    void skipDropsAHalfArmedCommand() {
        IngressEvent event = new IngressEvent();
        event.prepare(2);
        event.enter(new NewOrder("ETH-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC, 50L, 1, null));
        event.skip();
        assertEquals(IngressEvent.Kind.SKIP, event.kind());
        assertNull(event.order());
    }
}
