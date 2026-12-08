package exchange.disruptor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class MultiProducerSequencerTest {
    @Test
    void capacityMustBeAPowerOfTwo() {
        assertThrows(IllegalArgumentException.class,
                () -> new MultiProducerSequencer(3, new BlockingWaitStrategy(), new Sequence(Sequence.INITIAL)));
        assertThrows(IllegalArgumentException.class,
                () -> new MultiProducerSequencer(1, new BlockingWaitStrategy(), new Sequence(Sequence.INITIAL)));
    }

    @Test
    void aGapHidesALaterPublishFromTheContiguousCursor() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        MultiProducerSequencer sequencer = new MultiProducerSequencer(8, new BlockingWaitStrategy(), gating);
        long first = sequencer.next();
        long second = sequencer.next();
        assertEquals(0L, first);
        assertEquals(1L, second);
        sequencer.publish(second);
        assertFalse(sequencer.isAvailable(first));
        assertTrue(sequencer.isAvailable(second));
        assertEquals(first - 1, sequencer.highestPublished(first, second));
        sequencer.publish(first);
        assertEquals(second, sequencer.highestPublished(first, second));
    }

    @Test
    void availabilityFlagsChangeWhenASlotIsReused() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        MultiProducerSequencer sequencer = new MultiProducerSequencer(4, new BlockingWaitStrategy(), gating);
        long first = sequencer.next();
        sequencer.publish(first);
        gating.set(first);
        long reused = first;
        for (int step = 0; step < 4; step++) {
            reused = sequencer.next();
            sequencer.publish(reused);
            gating.set(reused);
        }
        assertEquals(first + 4, reused);
        assertFalse(sequencer.isAvailable(first));
        assertTrue(sequencer.isAvailable(reused));
    }

    @Test
    @Timeout(5)
    void aClaimPastTheRingWaitsForTheGatingSequence() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        AtomicInteger parks = new AtomicInteger();
        MultiProducerSequencer sequencer = new MultiProducerSequencer(4, new BlockingWaitStrategy(), parks::incrementAndGet, gating);
        for (int step = 0; step < 4; step++) {
            sequencer.publish(sequencer.next());
        }
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<Long> blocked = pool.submit(() -> sequencer.next());
        long deadline = System.nanoTime() + 1_000_000_000L;
        while (parks.get() == 0 && !blocked.isDone() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(blocked.isDone());
        assertTrue(parks.get() > 0);
        gating.set(0);
        assertEquals(4L, blocked.get(2, TimeUnit.SECONDS));
        pool.shutdownNow();
    }

    @Test
    @Timeout(10)
    void concurrentClaimsAreUniqueAndCoverTheRange() throws Exception {
        int threads = 4;
        int each = 250;
        int total = threads * each;
        Sequence gating = new Sequence(Sequence.INITIAL);
        MultiProducerSequencer sequencer = new MultiProducerSequencer(32, new BlockingWaitStrategy(), gating);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        ConcurrentLinkedQueue<Long> claimed = new ConcurrentLinkedQueue<>();
        CyclicBarrier start = new CyclicBarrier(threads);
        List<Future<?>> futures = new ArrayList<>();
        for (int thread = 0; thread < threads; thread++) {
            futures.add(pool.submit(() -> {
                start.await();
                for (int step = 0; step < each; step++) {
                    long sequence = sequencer.next();
                    claimed.add(sequence);
                    sequencer.publish(sequence);
                }
                return null;
            }));
        }
        long consumed = Sequence.INITIAL;
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (consumed < total - 1L) {
            if (System.nanoTime() > deadline) {
                fail("consumer stalled at " + consumed + " cursor " + sequencer.cursor());
            }
            long published = sequencer.highestPublished(consumed + 1, sequencer.cursor());
            if (published > consumed) {
                consumed = published;
                gating.set(consumed);
            } else {
                Thread.onSpinWait();
            }
        }
        for (Future<?> future : futures) {
            future.get(2, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(total, claimed.size());
        Set<Long> unique = new HashSet<>(claimed);
        assertEquals(total, unique.size());
        assertTrue(unique.contains(0L));
        assertTrue(unique.contains(total - 1L));
    }
}
