package exchange.disruptor;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SequenceTest {
    @Test
    void compareAndSetRejectsAStaleExpectation() {
        Sequence sequence = new Sequence(4);
        assertFalse(sequence.compareAndSet(3, 9));
        assertEquals(4, sequence.get());
        assertTrue(sequence.compareAndSet(4, 9));
        assertEquals(9, sequence.get());
    }

    @Test
    void setIsVisibleToAnotherThread() throws Exception {
        Sequence sequence = new Sequence(0);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<Long> read = pool.submit(() -> {
            while (sequence.get() == 0) {
                Thread.onSpinWait();
            }
            return sequence.get();
        });
        sequence.set(7);
        assertEquals(7, read.get());
        pool.shutdown();
    }

    @Test
    void concurrentAddsDoNotLoseUpdates() throws Exception {
        Sequence sequence = new Sequence(0);
        int threads = 8;
        int each = 1_000;
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> futures = new ArrayList<>();
        for (int thread = 0; thread < threads; thread++) {
            futures.add(pool.submit(() -> {
                start.await();
                for (int step = 0; step < each; step++) {
                    sequence.addAndGet(1);
                }
                return null;
            }));
        }
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();
        assertEquals(threads * each, sequence.get());
    }
}
