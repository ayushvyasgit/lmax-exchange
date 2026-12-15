package exchange.perf;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LatencyProbesTest {
    @Test
    void aSecondStartIsRefusedUntilTheFirstProbePublishes() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        LatencyProbes probes = new LatencyProbes(plan -> {
            calls.incrementAndGet();
            inside.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the test did not release the probe");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", interrupted);
            }
            return new LatencyReport(
                    true,
                    true,
                    plan.symbol(),
                    plan.warmup(),
                    plan.iterations(),
                    42,
                    100,
                    null,
                    List.of()
            );
        });

        assertFalse(probes.running());
        assertFalse(probes.latest().ran());
        ProbePlan plan = new ProbePlan("ETH-USD", 0, 1);
        Thread starter = new Thread(() -> probes.start(plan));
        starter.start();
        assertTrue(inside.await(5, TimeUnit.SECONDS));
        assertTrue(probes.running());
        assertThrows(ProbeBusyException.class, () -> probes.start(plan));
        assertEquals(1, calls.get());
        release.countDown();
        starter.join(5_000);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (probes.running() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(probes.running());
        assertTrue(probes.latest().ran());
        assertTrue(probes.latest().ok());
        assertEquals("ETH-USD", probes.latest().symbol());
        assertEquals(42, probes.latest().measuredAtMillis());
        probes.start(new ProbePlan("BTC-USD", 0, 1));
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while ((probes.running() || probes.latest().symbol().equals("ETH-USD")) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertEquals("BTC-USD", probes.latest().symbol());
        assertEquals(2, calls.get());
    }

    @Test
    void aProbeThatThrowsIsPublishedAsAFault() throws Exception {
        LatencyProbes probes = new LatencyProbes(plan -> {
            throw new IllegalStateException("offer did not rest");
        });
        probes.start(ProbePlan.defaults());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while ((probes.running() || !probes.latest().ran()) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(probes.running());
        assertTrue(probes.latest().ran());
        assertFalse(probes.latest().ok());
        assertEquals("offer did not rest", probes.latest().fault());
        assertTrue(probes.latest().paths().isEmpty());
        assertEquals(ProbePlan.DEFAULT_SYMBOL, probes.latest().symbol());
    }
}
