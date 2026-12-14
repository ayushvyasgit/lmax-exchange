package exchange.durability;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchingEngine;
import exchange.journal.JournalChain;
import exchange.snapshot.BookImage;
import exchange.snapshot.ExchangeSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotArchiveTest {
    @TempDir
    Path dir;

    @Test
    void anImageIsStoredByIdAndReadBack() throws Exception {
        BookImage image = traded();
        int chain = 0xabcde123;
        ExchangeSnapshot shot = new ExchangeSnapshot(4, 7, chain, image);
        Path file = dir.resolve(SnapshotFile.name(4));
        SnapshotFile.write(file, shot);

        ExchangeSnapshot read = SnapshotFile.read(file);
        assertEquals(shot, read);
        assertEquals(image, read.image());
        assertEquals(7L, read.journalIndex());
        assertEquals(JournalChain.hex(chain), JournalChain.hex(read.journalChain()));
        String text = Files.readString(file);
        assertTrue(text.startsWith("SNAP 1\nID 4\nINDEX 7\nCHAIN " + JournalChain.hex(chain) + "\nIMAGE 1\n"));
        assertTrue(text.endsWith("END\n"));
    }

    @Test
    void theArchiveSkipsATornFileAndKeepsTheFinishedOnes() throws Exception {
        Path archive = dir.resolve("snapshots");
        SnapshotArchive store = SnapshotArchive.open(archive);
        ExchangeSnapshot older = new ExchangeSnapshot(1, 0, JournalChain.GENESIS, BookImage.empty());
        ExchangeSnapshot newer = new ExchangeSnapshot(3, 2, 0x10, traded());
        store.save(older);
        store.save(newer);
        assertEquals(List.of(older, newer), store.snapshots());

        Files.writeString(archive.resolve("0000000000000002.snap"), "SNAP 1\nID 2\n");
        SnapshotArchive reopened = SnapshotArchive.open(archive);
        assertEquals(1, reopened.torn());
        assertEquals(2, reopened.snapshots().size());
        assertEquals(1L, reopened.snapshots().get(0).id());
        assertEquals(3L, reopened.snapshots().get(1).id());
        assertEquals(newer.image(), reopened.snapshots().get(1).image());
    }

    @Test
    void anIdThatDoesNotMatchTheFileNameIsRefused() throws Exception {
        Path archive = dir.resolve("snapshots");
        Files.createDirectories(archive);
        ExchangeSnapshot shot = new ExchangeSnapshot(2, 0, JournalChain.GENESIS, BookImage.empty());
        SnapshotFile.write(archive.resolve(SnapshotFile.name(1)), shot);
        DurableException error = assertThrows(DurableException.class, () -> SnapshotArchive.open(archive));
        assertEquals("snapshot id does not match the file", error.getMessage());
    }

    @Test
    void theSameIdCannotBeStoredTwice() {
        SnapshotArchive store = SnapshotArchive.open(dir.resolve("snapshots"));
        ExchangeSnapshot shot = new ExchangeSnapshot(1, 0, JournalChain.GENESIS, BookImage.empty());
        store.save(shot);
        DurableException error = assertThrows(DurableException.class, () -> store.save(shot));
        assertEquals("snapshot 1 is already stored", error.getMessage());
        assertEquals(1, store.snapshots().size());
    }

    @Test
    void anEmptyJournalCannotCarryABook() {
        assertThrows(IllegalArgumentException.class,
                () -> new ExchangeSnapshot(1, 0, JournalChain.GENESIS, traded()));
        String text = SnapshotFile.encode(new ExchangeSnapshot(1, 2, 0x1, BookImage.empty()))
                .replace("INDEX 2\n", "INDEX 0\n");
        DurableException error = assertThrows(DurableException.class, () -> SnapshotFile.decode(text));
        assertEquals("snapshot is not an image", error.getMessage());
    }

    private static BookImage traded() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        engine.submit(new NewOrder(
                "BTC-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC, 6_500_000L, 2, "maker", "DESK"
        ));
        engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 6_500_000L, 2, "taker", "TAKER"
        ));
        return engine.image();
    }
}
