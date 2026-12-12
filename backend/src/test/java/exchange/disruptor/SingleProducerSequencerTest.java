package exchange.disruptor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SingleProducerSequencerTest {
    @Test
    void capacityMustBeAPowerOfTwo() {
        assertThrows(IllegalArgumentException.class,
                () -> new SingleProducerSequencer(3, new BlockingWaitStrategy(), new Sequence(Sequence.INITIAL)));
        assertThrows(IllegalArgumentException.class,
                () -> new SingleProducerSequencer(1, new BlockingWaitStrategy(), new Sequence(Sequence.INITIAL)));
        assertThrows(IllegalArgumentException.class,
                () -> new SingleProducerSequencer(4, new BlockingWaitStrategy()));
    }

    @Test
    void claimsPublishInOrderAndALaterSequenceCannotSkipAhead() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        SingleProducerSequencer sequencer = new SingleProducerSequencer(8, new BlockingWaitStrategy(), gating);
        assertEquals(-1L, sequencer.claimCursor());
        assertEquals(-1L, sequencer.publishedCursor());

        long first = sequencer.next();
        assertEquals(0L, first);
        assertEquals(0L, sequencer.claimCursor());
        assertEquals(-1L, sequencer.publishedCursor());
        assertFalse(sequencer.isAvailable(first));
        assertThrows(IllegalArgumentException.class, () -> sequencer.publish(first + 1));

        sequencer.publish(first);
        assertTrue(sequencer.isAvailable(first));
        assertEquals(first, sequencer.publishedCursor());

        long second = sequencer.next();
        sequencer.publish(second);
        assertEquals(1L, second);
        assertTrue(sequencer.isAvailable(first));
        assertTrue(sequencer.isAvailable(second));
        assertThrows(IllegalArgumentException.class, () -> sequencer.publish(second));
    }

    @Test
    void aWrappedSequenceIsNoLongerAvailable() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        SingleProducerSequencer sequencer = new SingleProducerSequencer(4, new BlockingWaitStrategy(), gating);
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
        assertEquals(reused, sequencer.publishedCursor());
    }

    @Test
    @Timeout(5)
    void theOwningThreadParksUntilTheConsumerMoves() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        AtomicInteger parks = new AtomicInteger();
        SingleProducerSequencer sequencer = new SingleProducerSequencer(
                4, new BlockingWaitStrategy(), parks::incrementAndGet, gating);
        AtomicBoolean failed = new AtomicBoolean();
        Thread producer = new Thread(() -> {
            try {
                for (int step = 0; step < 4; step++) {
                    sequencer.publish(sequencer.next());
                }
                long claimed = sequencer.next();
                if (claimed != 4L) {
                    failed.set(true);
                }
            } catch (RuntimeException | InterruptedException ex) {
                failed.set(true);
            }
        });
        producer.start();
        long deadline = System.nanoTime() + 1_000_000_000L;
        while (parks.get() == 0 && producer.isAlive() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(parks.get() > 0);
        assertTrue(producer.isAlive());
        gating.set(0L);
        producer.join(1_000);
        assertFalse(producer.isAlive());
        assertFalse(failed.get());
        assertEquals(4L, sequencer.claimCursor());
    }

    @Test
    @Timeout(5)
    void aSecondThreadCannotClaim() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        SingleProducerSequencer sequencer = new SingleProducerSequencer(4, new BlockingWaitStrategy(), gating);
        sequencer.next();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Long> other = pool.submit(sequencer::next);
            ExecutionException thrown = assertThrows(ExecutionException.class, () -> other.get(1, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, thrown.getCause());
            assertEquals("output ring has a single producer", thrown.getCause().getMessage());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(5)
    void haltUnblocksAParkedClaim() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        SingleProducerSequencer sequencer = new SingleProducerSequencer(2, new BlockingWaitStrategy(), gating);
        AtomicBoolean closed = new AtomicBoolean();
        Thread producer = new Thread(() -> {
            try {
                sequencer.publish(sequencer.next());
                sequencer.publish(sequencer.next());
                sequencer.next();
            } catch (IllegalStateException ex) {
                closed.set("output ring is closed".equals(ex.getMessage()));
            } catch (InterruptedException ex) {
                closed.set(false);
            }
        });
        producer.start();
        long deadline = System.nanoTime() + 1_000_000_000L;
        while (sequencer.claimCursor() < 1L && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        sequencer.halt();
        producer.join(1_000);
        assertFalse(producer.isAlive());
        assertTrue(closed.get());
        assertFalse(sequencer.isAccepting());
    }

    @Test
    @Timeout(5)
    void anInterruptWhileParkedAbortsTheClaim() throws Exception {
        Sequence gating = new Sequence(Sequence.INITIAL);
        SingleProducerSequencer sequencer = new SingleProducerSequencer(2, new BlockingWaitStrategy(), gating);
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread producer = new Thread(() -> {
            try {
                sequencer.publish(sequencer.next());
                sequencer.publish(sequencer.next());
                sequencer.next();
            } catch (InterruptedException ex) {
                interrupted.set(true);
            }
        });
        producer.start();
        long deadline = System.nanoTime() + 1_000_000_000L;
        while (sequencer.claimCursor() < 1L && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        producer.interrupt();
        producer.join(1_000);
        assertFalse(producer.isAlive());
        assertTrue(interrupted.get());
        assertEquals(1L, sequencer.claimCursor());
        assertEquals(1L, sequencer.publishedCursor());
    }
}
