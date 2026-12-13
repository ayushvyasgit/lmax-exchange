package exchange.snapshot;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.ingress.IngressEvent;
import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalOutcome;
import exchange.journal.JournalRecord;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotStoreTest {
    @Test
    void anEmptyStoreAnchorsTheOrigin() {
        SnapshotStore store = new SnapshotStore();
        ExchangeSnapshot shot = store.take(BookImage.empty(), new Journal(4).snapshot());
        assertEquals(1L, shot.id());
        assertEquals(0L, shot.journalIndex());
        assertEquals(JournalChain.GENESIS, shot.journalChain());
        assertTrue(shot.image().isEmpty());

        SnapshotStore.Catalog catalog = store.catalog();
        assertEquals(SnapshotStore.DEFAULT_CAPACITY, catalog.capacity());
        assertEquals(1L, catalog.taken());
        assertEquals(1, catalog.retained());
        assertEquals(0L, catalog.dropped());
        assertEquals(List.of(shot), catalog.entries());
        assertEquals(shot, store.find(1).orElseThrow());
        assertEquals(Optional.empty(), store.find(2));
        assertThrows(IllegalArgumentException.class, () -> new SnapshotStore(0));
        assertThrows(IllegalArgumentException.class, () -> new ExchangeSnapshot(1, 0, 1, BookImage.empty()));
    }

    @Test
    void anOpenRecordIsRefusedAndASealedTipIsKept() {
        Journal journal = new Journal(4);
        SnapshotStore store = new SnapshotStore(2);
        journal.append(enter("one"), 0L);
        IllegalStateException open = assertThrows(IllegalStateException.class,
                () -> store.take(BookImage.empty(), journal.snapshot()));
        assertEquals("a journal record is still open", open.getMessage());
        assertEquals(0, store.catalog().taken());

        journal.seal(JournalOutcome.applied(1, "NEW", 1, List.of(), null, "BTC-USD"));
        ExchangeSnapshot shot = store.take(BookImage.empty(), journal.snapshot());
        assertEquals(1L, shot.journalIndex());
        assertEquals(journal.snapshot().chain(), shot.journalChain());
        assertEquals(JournalChain.hex(shot.journalChain()).length(), 8);

        Journal.Snapshot forged = new Journal.Snapshot(
                4,
                1,
                1,
                0,
                0,
                shot.journalChain() ^ 0xff,
                List.of(new JournalRecord(
                        1, 0, JournalChain.GENESIS, shot.journalChain(), "ENTER x",
                        journal.snapshot().entries().get(0).kind(),
                        journal.snapshot().entries().get(0).order(),
                        0,
                        journal.snapshot().entries().get(0).outcome()
                ))
        );
        assertThrows(IllegalArgumentException.class, () -> store.take(BookImage.empty(), forged));
    }

    @Test
    void theRingDropsTheOldestImageAndReadersKeepTheOldCatalog() {
        SnapshotStore store = new SnapshotStore(2);
        Journal journal = new Journal(4);
        ExchangeSnapshot first = store.take(BookImage.empty(), journal.snapshot());
        journal.append(enter("one"), 1L);
        journal.seal(JournalOutcome.applied(1, "NEW", 1, List.of(), null, "BTC-USD"));
        ExchangeSnapshot second = store.take(BookImage.empty(), journal.snapshot());
        SnapshotStore.Catalog held = store.catalog();

        journal.append(enter("two"), 2L);
        journal.seal(JournalOutcome.applied(2, "NEW", 2, List.of(), null, "BTC-USD"));
        ExchangeSnapshot third = store.take(BookImage.empty(), journal.snapshot());

        assertEquals(List.of(second, first), held.entries());
        assertEquals(2L, held.taken());
        SnapshotStore.Catalog catalog = store.catalog();
        assertEquals(List.of(third, second), catalog.entries());
        assertEquals(3L, catalog.taken());
        assertEquals(2, catalog.retained());
        assertEquals(1L, catalog.dropped());
        assertEquals(2L, third.journalIndex());
        assertEquals(journal.snapshot().chain(), third.journalChain());
        assertTrue(store.find(first.id()).isEmpty());
        assertEquals(second, store.find(second.id()).orElseThrow());
        assertEquals(1L, second.journalIndex());
        assertEquals(0L, first.journalIndex());
    }

    @Test
    void twoImagesAtTheSameIndexStayDistinct() {
        Journal journal = new Journal(4);
        journal.append(enter("one"), 0L);
        journal.seal(JournalOutcome.applied(1, "NEW", 1, List.of(), null, "BTC-USD"));
        SnapshotStore store = new SnapshotStore(4);
        ExchangeSnapshot first = store.take(BookImage.empty(), journal.snapshot());
        ExchangeSnapshot second = store.take(BookImage.empty(), journal.snapshot());
        assertEquals(1L, first.journalIndex());
        assertEquals(first.journalIndex(), second.journalIndex());
        assertEquals(first.journalChain(), second.journalChain());
        assertEquals(first.image(), second.image());
        assertEquals(2, store.catalog().retained());
        assertTrue(first.id() != second.id());
    }

    private static IngressEvent enter(String clientOrderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(0L);
        event.enter(new NewOrder(
                "BTC-USD",
                Side.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                10_000L,
                1,
                clientOrderId,
                "DESK"
        ));
        return event;
    }
}
