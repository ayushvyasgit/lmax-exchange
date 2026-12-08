package exchange.disruptor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RingBufferTest {
    @Test
    void slotsAreAllocatedOnceAndReusedOnWrap() throws Exception {
        Sequence consumer = new Sequence(Sequence.INITIAL);
        MultiProducerSequencer sequencer = new MultiProducerSequencer(4, new BlockingWaitStrategy(), consumer);
        int[] built = {0};
        RingBuffer<Slot> ring = new RingBuffer<>(sequencer, consumer, () -> {
            built[0]++;
            return new Slot();
        });
        assertEquals(4, built[0]);
        assertEquals(4, ring.capacity());
        Slot first = ring.get(0);
        assertSame(first, ring.get(4));
        assertNotSame(first, ring.get(1));
        assertEquals("....", ring.occupancy());

        long sequence = ring.next();
        assertEquals(0L, sequence);
        assertEquals("+...", ring.occupancy());
        ring.publish(sequence);
        assertEquals("#...", ring.occupancy());
        assertEquals(sequence, ring.publishedCursor());
        consumer.set(sequence);
        assertEquals("....", ring.occupancy());
        assertEquals(sequence, ring.publishedCursor());
    }

    @Test
    void aClaimedSlotThatIsNotPublishedStaysMarked() throws Exception {
        Sequence consumer = new Sequence(Sequence.INITIAL);
        MultiProducerSequencer sequencer = new MultiProducerSequencer(4, new BlockingWaitStrategy(), consumer);
        RingBuffer<Slot> ring = new RingBuffer<>(sequencer, consumer, Slot::new);
        long first = ring.next();
        long second = ring.next();
        ring.publish(second);
        assertEquals("+#..", ring.occupancy());
        assertEquals(Sequence.INITIAL, ring.publishedCursor());
        ring.publish(first);
        assertEquals("##..", ring.occupancy());
        assertEquals(second, ring.publishedCursor());
    }

    @Test
    void theFactoryRejectsANullEventAndABadCapacity() {
        Sequence consumer = new Sequence(Sequence.INITIAL);
        MultiProducerSequencer sequencer = new MultiProducerSequencer(2, new BlockingWaitStrategy(), consumer);
        assertThrows(NullPointerException.class, () -> new RingBuffer<Slot>(sequencer, consumer, () -> null));
        assertThrows(IllegalArgumentException.class,
                () -> new MultiProducerSequencer(6, new BlockingWaitStrategy(), new Sequence(Sequence.INITIAL)));
    }

    /** A stand-in slot. The ring does not care what the business event looks like. */
    private static final class Slot {
    }
}
