package exchange.output;

import exchange.disruptor.BlockingWaitStrategy;
import exchange.domain.DepthSnapshot;
import exchange.domain.Instrument;
import exchange.engine.MatchingEngine;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutputRingTest {
    @Test
    void occupancyMarksAClaimThenAPublishThenAFreeSlot() throws Exception {
        OutputRing ring = new OutputRing(8, new BlockingWaitStrategy(), null);
        assertEquals("........", ring.occupancy());
        assertEquals(-1L, ring.claimCursor());
        assertEquals(-1L, ring.publishedCursor());
        assertEquals(-1L, ring.consumerSequence());

        long first = ring.next();
        assertEquals('+', ring.occupancy().charAt(0));
        ring.publish(first);
        assertEquals('#', ring.occupancy().charAt(0));

        long second = ring.next();
        long third = ring.next();
        ring.publish(second);
        assertEquals("#+", ring.occupancy().substring(1, 3));
        ring.consumerSequenceRef().set(first);
        assertEquals('.', ring.occupancy().charAt(0));
        ring.publish(third);
        assertEquals(".##.....", ring.occupancy());
    }

    @Test
    void aWrappedSequenceReusesTheSameSlotAndPrepareClearsIt() throws Exception {
        OutputRing ring = new OutputRing(4, new BlockingWaitStrategy(), null);
        OutputEvent first = null;
        for (int step = 0; step < 4; step++) {
            long sequence = ring.next();
            OutputEvent event = ring.get(sequence);
            if (step == 0) {
                first = event;
            }
            event.prepare(sequence);
            event.unsubscribe(step + 1L);
            ring.publish(sequence);
        }
        assertEquals(OutputEvent.Kind.UNSUBSCRIBE, first.kind());
        ring.consumerSequenceRef().set(3L);
        long wrapped = ring.next();
        assertEquals(4L, wrapped);
        assertSame(first, ring.get(wrapped));
        ring.get(wrapped).prepare(wrapped);
        assertEquals(OutputEvent.Kind.NONE, ring.get(wrapped).kind());
        assertEquals(0L, ring.get(wrapped).sessionId());
        ring.publish(wrapped);
        assertEquals(4L, ring.publishedCursor());
    }

    @Test
    void aSlotRejectsAMissingUnsubscribeAndASnapshotKeepsABlankAccountEmpty() {
        OutputEvent event = new OutputEvent();
        event.prepare(0L);
        assertThrows(IllegalArgumentException.class, () -> event.unsubscribe(0L));
        assertEquals(OutputEvent.Kind.NONE, event.kind());

        Instrument bitcoin = MatchingEngine.withDefaults().requireInstrument("BTC-USD");
        SnapshotPublication snapshot = new SnapshotPublication(
                4L,
                bitcoin,
                "  ",
                2,
                new DepthSnapshot("BTC-USD", 0L, List.of(), List.of()),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        );
        assertNull(snapshot.account());
        assertEquals("BTC-USD", snapshot.symbol());
        event.snapshot(snapshot);
        assertEquals(4L, event.sessionId());
        event.release();
        assertNull(event.snapshot());
        assertEquals(OutputEvent.Kind.SNAPSHOT, event.kind());
    }

    @Test
    void aPublicationRejectsASymbolThatDoesNotMatchTheInstrument() {
        Instrument bitcoin = MatchingEngine.withDefaults().requireInstrument("BTC-USD");
        assertThrows(IllegalArgumentException.class, () -> new MarketPublication(
                bitcoin,
                1L,
                new DepthSnapshot("ETH-USD", 1L, List.of(), List.of()),
                List.of(),
                List.of(),
                List.of()
        ));
        assertThrows(IllegalArgumentException.class, () -> new SnapshotPublication(
                0L,
                bitcoin,
                null,
                1,
                new DepthSnapshot("BTC-USD", 0L, List.of(), List.of()),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        ));
    }
}
