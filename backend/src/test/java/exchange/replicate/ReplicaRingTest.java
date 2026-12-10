package exchange.replicate;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplicaRingTest {
    @Test
    void framesLeaveInTheOrderTheyWerePublished() throws Exception {
        ReplicaRing ring = new ReplicaRing(8);
        int count = 40;
        List<Long> seen = new ArrayList<>();
        Thread consumer = new Thread(() -> {
            try {
                for (int i = 0; i < count; i++) {
                    seen.add(ring.take().frame().index());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        consumer.start();
        for (int i = 1; i <= count; i++) {
            ring.publish(frame(i));
        }
        consumer.join(3_000);
        assertFalse(consumer.isAlive());
        assertEquals(count, seen.size());
        for (int i = 0; i < count; i++) {
            assertEquals(i + 1L, seen.get(i));
        }
    }

    @Test
    void aFullRingParksThePublisherUntilTheConsumerTakes() throws Exception {
        ReplicaRing ring = new ReplicaRing(2);
        ring.publish(frame(1));
        ring.publish(frame(2));
        AtomicReference<Long> third = new AtomicReference<>();
        Thread producer = new Thread(() -> {
            try {
                ring.publish(frame(3));
                third.set(3L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();
        awaitState(producer, Thread.State.WAITING);
        assertNull(third.get());

        assertEquals(1L, ring.take().frame().index());
        producer.join(3_000);
        assertFalse(producer.isAlive());
        assertEquals(3L, third.get());
        assertEquals(2L, ring.take().frame().index());
        assertEquals(3L, ring.take().frame().index());
    }

    @Test
    void closingWakesAParkedPublisherAndAParkedConsumer() throws Exception {
        ReplicaRing full = new ReplicaRing(1);
        full.publish(frame(1));
        AtomicReference<Throwable> publishError = new AtomicReference<>();
        Thread producer = new Thread(() -> {
            try {
                full.publish(frame(2));
            } catch (RuntimeException ex) {
                publishError.set(ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();
        awaitState(producer, Thread.State.WAITING);
        full.close();
        producer.join(3_000);
        assertFalse(producer.isAlive());
        assertTrue(publishError.get() instanceof IllegalStateException);
        assertEquals("replica ring is closed", publishError.get().getMessage());

        ReplicaRing idle = new ReplicaRing(2);
        AtomicReference<ReplicaRing.Delivery> taken = new AtomicReference<>(new ReplicaRing.Delivery(0L, frame(99)));
        Thread consumer = new Thread(() -> {
            try {
                taken.set(idle.take());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        consumer.start();
        awaitState(consumer, Thread.State.WAITING);
        idle.close();
        consumer.join(3_000);
        assertFalse(consumer.isAlive());
        assertNull(taken.get());
    }

    @Test
    void capacityMustBeAPowerOfTwoAndTheFrameIsRequired() {
        assertThrows(IllegalArgumentException.class, () -> new ReplicaRing(0));
        assertThrows(IllegalArgumentException.class, () -> new ReplicaRing(3));
        assertThrows(IllegalArgumentException.class, () -> new ReplicaRing(-1));
        ReplicaRing ring = new ReplicaRing(1);
        assertEquals(1, ring.capacity());
        assertThrows(NullPointerException.class, () -> ring.publish(null));
    }

    private static ReplicaFrame frame(long index) {
        return new ReplicaFrame(index, index, 0, 0, "CANCEL " + index);
    }

    private static void awaitState(Thread thread, Thread.State state) throws InterruptedException {
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (thread.getState() != state) {
            if (!thread.isAlive() || System.nanoTime() > deadline) {
                throw new AssertionError("thread stayed " + thread.getState());
            }
            Thread.onSpinWait();
        }
    }
}
