package exchange.journal;

import exchange.domain.AccountRegistry;
import exchange.domain.ExecutionReport;
import exchange.domain.InstrumentRegistry;
import exchange.domain.Trade;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Rebuilds a book by decoding each sealed line and applying it to a fresh engine.
 * The fresh trade ids, order ids, and faults have to equal the ones sealed on the log.
 * A window that has dropped records, or a record that is still open, is checked for its
 * checksum and then left alone: those bytes are not the whole book.
 */
public final class JournalReplayer {
    private JournalReplayer() {
    }

    public static ReplayReport replay(
            Journal.Snapshot snapshot,
            InstrumentRegistry instruments,
            AccountRegistry accounts
    ) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(instruments, "instruments");
        Objects.requireNonNull(accounts, "accounts");
        Check check = verify(snapshot);
        if (!check.prefix()) {
            return report(snapshot, check.chainValid(), false, 0, 0, check.mismatches());
        }
        if (snapshot.entries().isEmpty()) {
            return report(snapshot, true, true, 0, 0, List.of());
        }
        MatchingEngine engine = new MatchingEngine(instruments, accounts);
        ApplyResult applied = apply(engine, snapshot.entries());
        return report(snapshot, true, true, applied.compared(), applied.matched(), applied.mismatches());
    }

    /**
     * Applies sealed lines to an engine that already holds the book those lines continue from.
     * The first broken line stops the apply. A fault the log expected is a match, not a stop.
     */
    public static ApplyResult apply(MatchingEngine engine, List<JournalRecord> records) {
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(records, "records");
        List<ReplayMismatch> mismatches = new ArrayList<>();
        int compared = 0;
        int matched = 0;
        for (JournalRecord record : records) {
            compared++;
            if (record.open()) {
                mismatches.add(new ReplayMismatch(record.index(), "OPEN", "sealed", "open"));
                break;
            }
            JournalCodec.Command command;
            try {
                command = JournalCodec.decode(record.line());
            } catch (JournalFormatException ex) {
                mismatches.add(new ReplayMismatch(record.index(), "LINE", record.line(), ex.getMessage()));
                break;
            }
            if (command.kind() != record.kind()) {
                mismatches.add(new ReplayMismatch(
                        record.index(),
                        "KIND",
                        record.kind().name(),
                        command.kind().name()
                ));
                break;
            }
            try {
                MatchResult result = command.kind() == JournalKind.ENTER
                        ? engine.submit(command.order())
                        : engine.cancel(command.cancelOrderId());
                if (!record.outcome().applied()) {
                    mismatches.add(new ReplayMismatch(
                            record.index(),
                            "APPLIED",
                            record.outcome().fault(),
                            result.order().status().name()
                    ));
                    continue;
                }
                if (same(record, result, mismatches)) {
                    matched++;
                }
            } catch (RuntimeException ex) {
                if (record.outcome().applied()) {
                    mismatches.add(new ReplayMismatch(record.index(), "FAULT", "", faultCode(ex)));
                    continue;
                }
                if (faultAgrees(record, ex, mismatches)) {
                    matched++;
                }
            }
        }
        return new ApplyResult(compared, matched, mismatches);
    }

    private static boolean same(JournalRecord record, MatchResult result, List<ReplayMismatch> mismatches) {
        JournalOutcome outcome = record.outcome();
        boolean ok = true;
        if (result.order().id() != outcome.orderId()) {
            mismatches.add(mismatch(record, "ORDER_ID", Long.toString(outcome.orderId()), Long.toString(result.order().id())));
            ok = false;
        }
        if (!result.order().status().name().equals(outcome.status())) {
            mismatches.add(mismatch(record, "STATUS", outcome.status(), result.order().status().name()));
            ok = false;
        }
        long sequence = engineSequence(result);
        if (sequence != outcome.engineSequence()) {
            mismatches.add(mismatch(record, "ENGINE_SEQUENCE", Long.toString(outcome.engineSequence()), Long.toString(sequence)));
            ok = false;
        }
        List<Long> trades = new ArrayList<>(result.trades().size());
        for (Trade trade : result.trades()) {
            trades.add(trade.tradeId());
        }
        if (!trades.equals(outcome.tradeIds())) {
            mismatches.add(mismatch(record, "TRADE_IDS", outcome.tradeIds().toString(), trades.toString()));
            ok = false;
        }
        String reason = result.order().rejectReason() == null ? "" : result.order().rejectReason().name();
        String expectedReason = outcome.rejectReason() == null ? "" : outcome.rejectReason();
        if (!reason.equals(expectedReason)) {
            mismatches.add(mismatch(record, "REJECT_REASON", expectedReason, reason));
            ok = false;
        }
        if (!Objects.equals(result.order().symbol(), outcome.symbol())) {
            mismatches.add(mismatch(record, "SYMBOL", outcome.symbol(), result.order().symbol()));
            ok = false;
        }
        return ok;
    }

    private static boolean faultAgrees(JournalRecord record, RuntimeException failure, List<ReplayMismatch> mismatches) {
        String fault = faultCode(failure);
        String message = failure.getMessage() == null ? "" : failure.getMessage();
        String expectedMessage = record.outcome().faultMessage() == null ? "" : record.outcome().faultMessage();
        boolean ok = true;
        if (!fault.equals(record.outcome().fault())) {
            mismatches.add(mismatch(record, "FAULT", record.outcome().fault(), fault));
            ok = false;
        }
        if (!message.equals(expectedMessage)) {
            mismatches.add(mismatch(record, "FAULT_MESSAGE", expectedMessage, message));
            ok = false;
        }
        return ok;
    }

    private static long engineSequence(MatchResult result) {
        long sequence = result.order().sequence();
        for (ExecutionReport report : result.reports()) {
            if (report.sequence() > sequence) {
                sequence = report.sequence();
            }
        }
        return sequence;
    }

    private static String faultCode(RuntimeException failure) {
        if (failure instanceof MatchingException matching) {
            return matching.code().name();
        }
        return failure.getClass().getSimpleName();
    }

    private static ReplayMismatch mismatch(JournalRecord record, String field, String expected, String actual) {
        return new ReplayMismatch(record.index(), field, expected, actual);
    }

    private static Check verify(Journal.Snapshot snapshot) {
        List<ReplayMismatch> mismatches = new ArrayList<>();
        List<JournalRecord> entries = snapshot.entries();
        boolean chainValid = true;
        if (entries.isEmpty()) {
            if (snapshot.pending() != 0 || snapshot.retained() != 0 || snapshot.dropped() != snapshot.appended()) {
                mismatches.add(new ReplayMismatch(
                        0,
                        "CHAIN",
                        Long.toString(snapshot.appended()),
                        Long.toString(snapshot.dropped())
                ));
                return new Check(false, false, mismatches);
            }
            if (snapshot.appended() == 0) {
                if (snapshot.chain() != JournalChain.GENESIS) {
                    mismatches.add(new ReplayMismatch(
                            0,
                            "CHAIN",
                            JournalChain.hex(JournalChain.GENESIS),
                            JournalChain.hex(snapshot.chain())
                    ));
                    return new Check(false, false, mismatches);
                }
                return new Check(true, true, mismatches);
            }
            return new Check(true, false, mismatches);
        }
        if (snapshot.dropped() == 0 && entries.get(0).previousChain() != JournalChain.GENESIS) {
            mismatches.add(new ReplayMismatch(
                    entries.get(0).index(),
                    "CHAIN",
                    JournalChain.hex(JournalChain.GENESIS),
                    JournalChain.hex(entries.get(0).previousChain())
            ));
            chainValid = false;
        }
        int rolling = entries.get(0).previousChain();
        for (int i = 0; chainValid && i < entries.size(); i++) {
            JournalRecord record = entries.get(i);
            if (record.previousChain() != rolling) {
                mismatches.add(new ReplayMismatch(
                        record.index(),
                        "CHAIN",
                        JournalChain.hex(rolling),
                        JournalChain.hex(record.previousChain())
                ));
                chainValid = false;
                break;
            }
            int next = JournalChain.link(rolling, record.line());
            if (next != record.chain()) {
                mismatches.add(new ReplayMismatch(
                        record.index(),
                        "CHAIN",
                        JournalChain.hex(next),
                        JournalChain.hex(record.chain())
                ));
                chainValid = false;
                break;
            }
            rolling = next;
        }
        if (chainValid && rolling != snapshot.chain()) {
            JournalRecord last = entries.get(entries.size() - 1);
            mismatches.add(new ReplayMismatch(
                    last.index(),
                    "CHAIN",
                    JournalChain.hex(rolling),
                    JournalChain.hex(snapshot.chain())
            ));
            chainValid = false;
        }
        boolean indexes = indexesMatch(snapshot, mismatches);
        boolean sealed = snapshot.pending() == 0;
        for (JournalRecord record : entries) {
            if (record.open()) {
                sealed = false;
                break;
            }
        }
        boolean prefix = chainValid && indexes && sealed && snapshot.dropped() == 0;
        return new Check(chainValid, prefix, mismatches);
    }

    private static boolean indexesMatch(Journal.Snapshot snapshot, List<ReplayMismatch> mismatches) {
        List<JournalRecord> entries = snapshot.entries();
        long expected = snapshot.appended() - snapshot.retained() + 1;
        for (JournalRecord record : entries) {
            if (record.index() != expected) {
                mismatches.add(new ReplayMismatch(record.index(), "INDEX", Long.toString(expected), Long.toString(record.index())));
                return false;
            }
            expected++;
        }
        if (entries.get(entries.size() - 1).index() != snapshot.appended()) {
            JournalRecord last = entries.get(entries.size() - 1);
            mismatches.add(new ReplayMismatch(
                    last.index(),
                    "INDEX",
                    Long.toString(snapshot.appended()),
                    Long.toString(last.index())
            ));
            return false;
        }
        return true;
    }

    private static ReplayReport report(
            Journal.Snapshot snapshot,
            boolean chainValid,
            boolean complete,
            int compared,
            int matched,
            List<ReplayMismatch> mismatches
    ) {
        return new ReplayReport(
                snapshot.appended(),
                snapshot.retained(),
                snapshot.dropped(),
                snapshot.pending(),
                chainValid,
                complete,
                compared,
                matched,
                mismatches
        );
    }

    private record Check(boolean chainValid, boolean prefix, List<ReplayMismatch> mismatches) {
    }

    /** How many sealed lines were applied, and where they disagreed. */
    public record ApplyResult(int compared, int matched, List<ReplayMismatch> mismatches) {
        public ApplyResult {
            if (compared < 0 || matched < 0 || matched > compared) {
                throw new IllegalArgumentException("replay counts are inconsistent");
            }
            mismatches = List.copyOf(mismatches);
        }
    }
}
