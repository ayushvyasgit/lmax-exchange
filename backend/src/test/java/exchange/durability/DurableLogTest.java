package exchange.durability;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalCodec;
import exchange.journal.JournalKind;
import exchange.journal.JournalOutcome;
import exchange.journal.JournalRecord;
import exchange.ingress.IngressEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DurableLogTest {
    @TempDir
    Path dir;

    @Test
    void aNewFileIsAHeaderAndASealedLineReopensWithTheSameChain() throws Exception {
        Path file = dir.resolve("journal.log");
        JournalRecord first;
        JournalRecord second;
        try (DurableLog log = DurableLog.open(file)) {
            assertEquals(0L, log.sealed());
            assertEquals(JournalChain.GENESIS, log.chain());
            assertEquals(0L, log.dropped());
            assertTrue(Files.readString(file).equals("DURABLE 1\n"));

            first = record(1, enter("maker", Side.SELL, 100L, 3, "DESK"), applied(1));
            log.append(first);
            second = recordAfter(log, 2, enter("taker", Side.BUY, 100L, 1, "TAKER"), filled(2));
            log.append(second);
            assertEquals(2L, log.sealed());
            assertEquals(second.chain(), log.chain());
            assertEquals(List.of(first, second), log.records());
            String text = Files.readString(file);
            assertTrue(text.contains(first.line()));
            assertTrue(text.contains(second.line()));
            assertEquals(first.line(), JournalCodec.encodeEnter(first.order()));
        }

        try (DurableLog reopened = DurableLog.open(file)) {
            assertEquals(List.of(first, second), reopened.records());
            assertEquals(second.chain(), reopened.chain());
            assertEquals(0L, reopened.dropped());
            assertEquals(0L, reopened.tornBytes());
            JournalRecord third = recordAfter(reopened, 3, cancel(1), JournalOutcome.failed("ORDER_NOT_WORKING", "not working"));
            reopened.append(third);
            assertEquals(3L, reopened.sealed());
            assertEquals(third.previousChain(), second.chain());
        }
    }

    @Test
    void aTornTailIsDiscardedAndTheSealedPrefixStays() throws Exception {
        Path file = dir.resolve("journal.log");
        JournalRecord first;
        try (DurableLog log = DurableLog.open(file)) {
            first = record(1, enter("maker", Side.SELL, 100L, 1, "DESK"), applied(1));
            log.append(first);
        }
        byte[] sealed = Files.readAllBytes(file);
        byte[] fragment = "J1 2 ".getBytes(StandardCharsets.UTF_8);
        byte[] torn = new byte[sealed.length + fragment.length];
        System.arraycopy(sealed, 0, torn, 0, sealed.length);
        System.arraycopy(fragment, 0, torn, sealed.length, fragment.length);
        Files.write(file, torn);

        try (DurableLog log = DurableLog.open(file)) {
            assertEquals(List.of(first), log.records());
            assertEquals(5L, log.tornBytes());
            assertTrue(Files.readString(file).endsWith("\n"));
            assertEquals(sealed.length, Files.size(file));
            JournalRecord second = recordAfter(log, 2, enter("taker", Side.BUY, 100L, 1, "TAKER"), filled(2));
            log.append(second);
            assertEquals(2L, log.sealed());
        }
    }

    @Test
    void aCompleteLineThatDoesNotLinkStaysOnDisk() throws Exception {
        Path file = dir.resolve("journal.log");
        JournalRecord first;
        try (DurableLog log = DurableLog.open(file)) {
            first = record(1, enter("maker", Side.SELL, 100L, 1, "DESK"), applied(1));
            log.append(first);
        }
        String broken = Files.readString(file) + "J1 2 0 00000000 00000000 9:CANCEL 99 FAULT ERROR 1:x\n";
        Files.writeString(file, broken);
        DurableException error = assertThrows(DurableException.class, () -> DurableLog.open(file));
        assertTrue(error.getMessage().startsWith("checksum ") || error.getMessage().contains("does not follow")
                || error.getMessage().contains("line is not a command"));
        assertEquals(broken, Files.readString(file));
        assertTrue(Files.readString(file).contains(first.line()));
    }

    @Test
    void aGapOrABrokenLinkIsRefusedBeforeTheFileChanges() throws Exception {
        Path file = dir.resolve("journal.log");
        try (DurableLog log = DurableLog.open(file)) {
            JournalRecord first = record(1, enter("maker", Side.SELL, 100L, 1, "DESK"), applied(1));
            log.append(first);
            long bytes = log.bytes();
            JournalRecord skipped = record(3, enter("taker", Side.BUY, 100L, 1, "TAKER"), filled(3));
            DurableException gap = assertThrows(DurableException.class, () -> log.append(skipped));
            assertTrue(gap.getMessage().contains("expected index 2"));
            JournalRecord linked = record(2, enter("taker", Side.BUY, 100L, 1, "TAKER"), filled(2));
            JournalRecord unlinked = new JournalRecord(
                    2L,
                    linked.ringSequence(),
                    JournalChain.GENESIS,
                    JournalChain.link(JournalChain.GENESIS, linked.line()),
                    linked.line(),
                    linked.kind(),
                    linked.order(),
                    linked.cancelOrderId(),
                    linked.outcome()
            );
            DurableException link = assertThrows(DurableException.class, () -> log.append(unlinked));
            assertTrue(link.getMessage().contains("does not follow"));
            assertEquals(bytes, log.bytes());
            assertEquals(1, log.records().size());
            assertThrows(DurableException.class, () -> log.append(log.records().get(0)));
        }
    }

    @Test
    void dropThroughKeepsTheSuffixAndTheNextLineContinues() throws Exception {
        Path file = dir.resolve("journal.log");
        JournalRecord first;
        JournalRecord second;
        JournalRecord third;
        try (DurableLog log = DurableLog.open(file)) {
            first = record(1, enter("one", Side.SELL, 100L, 1, "DESK"), applied(1));
            log.append(first);
            second = recordAfter(log, 2, enter("two", Side.SELL, 101L, 1, "DESK"), applied(2));
            log.append(second);
            third = recordAfter(log, 3, enter("three", Side.BUY, 101L, 1, "TAKER"), filled(3));
            log.append(third);
            log.dropThrough(1);
            assertEquals(1L, log.dropped());
            assertEquals(3L, log.sealed());
            assertEquals(List.of(second, third), log.records());
            assertEquals(second.previousChain(), first.chain());
            String text = Files.readString(file);
            assertTrue(text.startsWith("DURABLE 1\nPREFIX 1 " + JournalChain.hex(first.chain()) + "\n"));
            assertTrue(text.contains(second.line()));
            assertFalse(text.contains(first.line()));
        }

        try (DurableLog reopened = DurableLog.open(file)) {
            assertEquals(List.of(second, third), reopened.records());
            assertEquals(1L, reopened.dropped());
            assertEquals(third.chain(), reopened.chain());
            JournalRecord fourth = recordAfter(reopened, 4, cancel(2), JournalOutcome.failed("ORDER_NOT_WORKING", "not working"));
            reopened.append(fourth);
            assertEquals(4L, reopened.sealed());
            assertEquals(1L, reopened.dropped());
        }
    }

    @Test
    void droppingTheTipLeavesTheChainForTheNextIndex() throws Exception {
        Path file = dir.resolve("journal.log");
        try (DurableLog log = DurableLog.open(file)) {
            JournalRecord first = record(1, enter("one", Side.SELL, 100L, 1, "DESK"), applied(1));
            log.append(first);
            log.dropThrough(1);
            assertEquals(0, log.records().size());
            assertEquals(1L, log.sealed());
            assertEquals(1L, log.dropped());
            assertEquals(first.chain(), log.chain());
            assertEquals("DURABLE 1\nPREFIX 1 " + JournalChain.hex(first.chain()) + "\n", Files.readString(file));
            JournalRecord second = recordAfter(log, 2, enter("two", Side.BUY, 100L, 1, "TAKER"), filled(2));
            log.append(second);
            assertEquals(List.of(second), log.records());
            assertEquals(2L, log.sealed());
            assertEquals(1L, log.dropped());
            assertEquals(first.chain(), second.previousChain());
        }
    }

    @Test
    void anOpenRecordAndAClosedFileAreRefused() throws Exception {
        Path file = dir.resolve("journal.log");
        DurableLog log = DurableLog.open(file);
        Journal journal = new Journal();
        journal.append(enter("open", Side.SELL, 100L, 1, "DESK"), 0L);
        assertThrows(DurableException.class, () -> log.append(journal.openRecord()));
        log.close();
        JournalRecord record = record(1, enter("one", Side.SELL, 100L, 1, "DESK"), applied(1));
        DurableException closed = assertThrows(DurableException.class, () -> log.append(record));
        assertEquals("journal file is closed", closed.getMessage());
        log.close();
    }

    @Test
    void aHeaderThatIsOnlyAFragmentIsRewrittenAndAForeignHeaderIsKept() throws Exception {
        Path torn = dir.resolve("torn.log");
        Files.writeString(torn, "DURAB");
        try (DurableLog log = DurableLog.open(torn)) {
            assertEquals(0L, log.sealed());
            assertEquals(5L, log.tornBytes());
            assertEquals("DURABLE 1\n", Files.readString(torn));
        }

        Path foreign = dir.resolve("foreign.log");
        Files.writeString(foreign, "NOT A JOURNAL\n");
        DurableException error = assertThrows(DurableException.class, () -> DurableLog.open(foreign));
        assertEquals("unknown journal header", error.getMessage());
        assertEquals("NOT A JOURNAL\n", Files.readString(foreign));

        Path garbage = dir.resolve("garbage.log");
        Files.writeString(garbage, "no newline");
        assertThrows(DurableException.class, () -> DurableLog.open(garbage));
        assertEquals("no newline", Files.readString(garbage));
    }

    private static JournalRecord recordAfter(DurableLog log, long index, IngressEvent event, JournalOutcome outcome) {
        int previous = log.chain();
        String line;
        JournalKind kind;
        NewOrder order = null;
        long cancelId = 0L;
        if (event.kind() == IngressEvent.Kind.ENTER) {
            kind = JournalKind.ENTER;
            order = event.order();
            line = JournalCodec.encodeEnter(order);
        } else {
            kind = JournalKind.CANCEL;
            cancelId = event.orderId();
            line = JournalCodec.encodeCancel(cancelId);
        }
        return new JournalRecord(
                index,
                event.sequence(),
                previous,
                JournalChain.link(previous, line),
                line,
                kind,
                order,
                cancelId,
                outcome
        );
    }

    private static JournalRecord record(long index, IngressEvent event, JournalOutcome outcome) {
        Journal journal = new Journal();
        journal.append(event, index);
        journal.seal(outcome);
        JournalRecord sealed = journal.snapshot().entries().get(0);
        if (sealed.index() == index) {
            return sealed;
        }
        return new JournalRecord(
                index,
                event.sequence(),
                sealed.previousChain(),
                sealed.chain(),
                sealed.line(),
                sealed.kind(),
                sealed.order(),
                sealed.cancelOrderId(),
                sealed.outcome()
        );
    }

    private static JournalOutcome applied(long orderId) {
        return JournalOutcome.applied(orderId, "NEW", orderId, List.of(), null, "BTC-USD");
    }

    private static JournalOutcome filled(long orderId) {
        return JournalOutcome.applied(orderId, "FILLED", orderId + 1, List.of(1L), null, "BTC-USD");
    }

    private static IngressEvent enter(String clientOrderId, Side side, long price, long quantity, String account) {
        IngressEvent event = new IngressEvent();
        event.prepare(0L);
        event.enter(new NewOrder(
                "BTC-USD", side, OrderType.LIMIT, TimeInForce.GTC, price, quantity, clientOrderId, account
        ));
        return event;
    }

    private static IngressEvent cancel(long orderId) {
        IngressEvent event = new IngressEvent();
        event.prepare(0L);
        event.cancel(orderId);
        return event;
    }
}
