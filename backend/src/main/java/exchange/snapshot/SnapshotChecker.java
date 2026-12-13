package exchange.snapshot;

import exchange.domain.AccountRegistry;
import exchange.domain.InstrumentRegistry;
import exchange.domain.Order;
import exchange.domain.Position;
import exchange.engine.MatchingEngine;
import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;
import exchange.journal.JournalReplayer;
import exchange.journal.ReplayMismatch;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Checks a snapshot against the journal and the live book.
 * When the retained window is the whole log, the lines up to the snapshot index are replayed
 * onto a fresh engine and that book has to equal the image. The lines after the index are
 * then applied on top of the image and that book has to equal the live one.
 * When a prefix has dropped out of the window, the image is the base and only the suffix runs.
 * A gap between the image and the first retained line is not recoverable.
 */
public final class SnapshotChecker {
    public static final int MAX_MISMATCHES = 32;

    private SnapshotChecker() {
    }

    public static SnapshotReport check(
            ExchangeSnapshot shot,
            Journal.Snapshot journal,
            BookImage live,
            InstrumentRegistry instruments,
            AccountRegistry accounts
    ) {
        Objects.requireNonNull(shot, "snapshot");
        Objects.requireNonNull(journal, "journal");
        Objects.requireNonNull(live, "live");
        Objects.requireNonNull(instruments, "instruments");
        Objects.requireNonNull(accounts, "accounts");

        List<SnapshotMismatch> mismatches = new ArrayList<>();
        boolean anchored = anchor(shot, journal, mismatches);
        boolean recoverable = anchored && contiguous(shot, journal, mismatches);
        boolean prefixChecked = false;
        int suffixApplied = 0;
        int suffixMatched = 0;
        boolean imageAgrees = false;

        if (recoverable && journal.dropped() == 0) {
            prefixChecked = true;
            MatchingEngine rebuilt = new MatchingEngine(instruments, accounts);
            JournalReplayer.ApplyResult prefix = JournalReplayer.apply(rebuilt, through(journal, shot.journalIndex()));
            copy("PREFIX", prefix, mismatches);
            if (!rebuilt.image().equals(shot.image())) {
                diff("PREFIX", shot.image(), rebuilt.image(), mismatches);
            }
        }

        if (recoverable) {
            MatchingEngine recovered = new MatchingEngine(instruments, accounts);
            try {
                recovered.install(shot.image());
                JournalReplayer.ApplyResult suffix = JournalReplayer.apply(recovered, after(journal, shot.journalIndex()));
                suffixApplied = suffix.compared();
                suffixMatched = suffix.matched();
                copy("SUFFIX", suffix, mismatches);
                imageAgrees = recovered.image().equals(live);
                if (!imageAgrees) {
                    diff("IMAGE", live, recovered.image(), mismatches);
                }
            } catch (RuntimeException ex) {
                add(mismatches, "IMAGE", shot.journalIndex(), "INSTALL", "", ex.getMessage());
            }
        }

        boolean agrees = anchored
                && recoverable
                && imageAgrees
                && suffixMatched == suffixApplied
                && mismatches.isEmpty();
        return new SnapshotReport(
                shot.id(),
                shot.journalIndex(),
                shot.journalChain(),
                journal.appended(),
                journal.dropped(),
                anchored,
                recoverable,
                prefixChecked,
                suffixApplied,
                suffixMatched,
                imageAgrees,
                agrees,
                mismatches
        );
    }

    private static boolean anchor(ExchangeSnapshot shot, Journal.Snapshot journal, List<SnapshotMismatch> mismatches) {
        if (shot.journalIndex() > journal.appended()) {
            add(mismatches, "ANCHOR", shot.journalIndex(), "INDEX",
                    Long.toString(journal.appended()), Long.toString(shot.journalIndex()));
            return false;
        }
        if (shot.journalIndex() == 0) {
            if (shot.journalChain() != JournalChain.GENESIS) {
                add(mismatches, "ANCHOR", 0, "CHAIN",
                        JournalChain.hex(JournalChain.GENESIS), JournalChain.hex(shot.journalChain()));
                return false;
            }
            return true;
        }
        if (shot.journalIndex() <= journal.dropped()) {
            if (shot.journalIndex() < journal.dropped() || journal.entries().isEmpty()) {
                long start = journal.entries().isEmpty() ? journal.appended() + 1 : journal.entries().get(0).index();
                add(mismatches, "ANCHOR", shot.journalIndex(), "GAP",
                        Long.toString(shot.journalIndex() + 1), Long.toString(start));
                return false;
            }
            JournalRecord first = journal.entries().get(0);
            if (first.index() != journal.dropped() + 1 || first.previousChain() != shot.journalChain()) {
                add(mismatches, "ANCHOR", shot.journalIndex(), "CHAIN",
                        JournalChain.hex(shot.journalChain()), JournalChain.hex(first.previousChain()));
                return false;
            }
            return true;
        }
        JournalRecord record = find(journal, shot.journalIndex());
        if (record == null) {
            add(mismatches, "ANCHOR", shot.journalIndex(), "INDEX", Long.toString(shot.journalIndex()), "missing");
            return false;
        }
        if (record.open()) {
            add(mismatches, "ANCHOR", record.index(), "OPEN", "sealed", "open");
            return false;
        }
        if (record.chain() != shot.journalChain()) {
            add(mismatches, "ANCHOR", record.index(), "CHAIN",
                    JournalChain.hex(record.chain()), JournalChain.hex(shot.journalChain()));
            return false;
        }
        return true;
    }

    private static boolean contiguous(ExchangeSnapshot shot, Journal.Snapshot journal, List<SnapshotMismatch> mismatches) {
        long expect = shot.journalIndex() + 1;
        for (JournalRecord record : journal.entries()) {
            if (record.index() <= shot.journalIndex()) {
                continue;
            }
            if (record.index() != expect) {
                add(mismatches, "ANCHOR", expect, "GAP", Long.toString(expect), Long.toString(record.index()));
                return false;
            }
            expect++;
        }
        if (expect != journal.appended() + 1) {
            add(mismatches, "ANCHOR", expect, "GAP", Long.toString(journal.appended()), Long.toString(expect - 1));
            return false;
        }
        return true;
    }

    private static List<JournalRecord> through(Journal.Snapshot journal, long index) {
        List<JournalRecord> records = new ArrayList<>();
        for (JournalRecord record : journal.entries()) {
            if (record.index() <= index) {
                records.add(record);
            }
        }
        return records;
    }

    private static List<JournalRecord> after(Journal.Snapshot journal, long index) {
        List<JournalRecord> records = new ArrayList<>();
        for (JournalRecord record : journal.entries()) {
            if (record.index() > index) {
                records.add(record);
            }
        }
        return records;
    }

    private static JournalRecord find(Journal.Snapshot journal, long index) {
        for (JournalRecord record : journal.entries()) {
            if (record.index() == index) {
                return record;
            }
        }
        return null;
    }

    private static void copy(String scope, JournalReplayer.ApplyResult applied, List<SnapshotMismatch> mismatches) {
        for (ReplayMismatch mismatch : applied.mismatches()) {
            add(mismatches, scope, mismatch.index(), mismatch.field(), mismatch.expected(), mismatch.actual());
        }
    }

    private static void diff(String scope, BookImage expected, BookImage actual, List<SnapshotMismatch> mismatches) {
        cursor(scope, "NEXT_ORDER_ID", expected.nextOrderId(), actual.nextOrderId(), mismatches);
        cursor(scope, "NEXT_TRADE_ID", expected.nextTradeId(), actual.nextTradeId(), mismatches);
        cursor(scope, "NEXT_SEQUENCE", expected.nextSequence(), actual.nextSequence(), mismatches);
        diffOrders(scope, expected.orders(), actual.orders(), mismatches);
        diffPositions(scope, expected.positions(), actual.positions(), mismatches);
        diffBooks(scope, expected.books(), actual.books(), mismatches);
    }

    private static void cursor(String scope, String field, long expected, long actual, List<SnapshotMismatch> mismatches) {
        if (expected != actual) {
            add(mismatches, scope, 0, field, Long.toString(expected), Long.toString(actual));
        }
    }

    private static void diffOrders(String scope, List<Order> expected, List<Order> actual, List<SnapshotMismatch> mismatches) {
        int left = 0;
        int right = 0;
        while ((left < expected.size() || right < actual.size()) && mismatches.size() < MAX_MISMATCHES) {
            if (left >= expected.size()) {
                Order extra = actual.get(right++);
                add(mismatches, scope, extra.id(), "ORDER", "", extra.toString());
                continue;
            }
            if (right >= actual.size()) {
                Order missing = expected.get(left++);
                add(mismatches, scope, missing.id(), "ORDER", missing.toString(), "");
                continue;
            }
            Order want = expected.get(left);
            Order got = actual.get(right);
            if (want.id() == got.id()) {
                if (!want.equals(got)) {
                    add(mismatches, scope, want.id(), "ORDER", want.toString(), got.toString());
                }
                left++;
                right++;
            } else if (want.id() < got.id()) {
                add(mismatches, scope, want.id(), "ORDER", want.toString(), "");
                left++;
            } else {
                add(mismatches, scope, got.id(), "ORDER", "", got.toString());
                right++;
            }
        }
    }

    private static void diffPositions(
            String scope,
            List<Position> expected,
            List<Position> actual,
            List<SnapshotMismatch> mismatches
    ) {
        int left = 0;
        int right = 0;
        while ((left < expected.size() || right < actual.size()) && mismatches.size() < MAX_MISMATCHES) {
            if (left >= expected.size()) {
                Position extra = actual.get(right++);
                add(mismatches, scope, 0, "POSITION", "", extra.accountId() + " " + extra.symbol());
                continue;
            }
            if (right >= actual.size()) {
                Position missing = expected.get(left++);
                add(mismatches, scope, 0, "POSITION", missing.accountId() + " " + missing.symbol(), "");
                continue;
            }
            Position want = expected.get(left);
            Position got = actual.get(right);
            int order = key(want).compareTo(key(got));
            if (order == 0) {
                if (!want.equals(got)) {
                    add(mismatches, scope, want.sequence(), "POSITION", want.toString(), got.toString());
                }
                left++;
                right++;
            } else if (order < 0) {
                add(mismatches, scope, 0, "POSITION", key(want), "");
                left++;
            } else {
                add(mismatches, scope, 0, "POSITION", "", key(got));
                right++;
            }
        }
    }

    private static void diffBooks(
            String scope,
            List<SymbolBook> expected,
            List<SymbolBook> actual,
            List<SnapshotMismatch> mismatches
    ) {
        int left = 0;
        int right = 0;
        while ((left < expected.size() || right < actual.size()) && mismatches.size() < MAX_MISMATCHES) {
            if (left >= expected.size()) {
                add(mismatches, scope, 0, "BOOK", "", actual.get(right++).symbol());
                continue;
            }
            if (right >= actual.size()) {
                add(mismatches, scope, 0, "BOOK", expected.get(left++).symbol(), "");
                continue;
            }
            SymbolBook want = expected.get(left);
            SymbolBook got = actual.get(right);
            int order = want.symbol().compareTo(got.symbol());
            if (order == 0) {
                if (want.sequence() != got.sequence()) {
                    add(mismatches, scope, want.sequence(), "SEQUENCE",
                            want.symbol() + " " + want.sequence(), got.symbol() + " " + got.sequence());
                }
                if (!want.resting().equals(got.resting())) {
                    add(mismatches, scope, 0, "RESTING", want.symbol() + " " + want.resting(), got.symbol() + " " + got.resting());
                }
                if (!want.trades().equals(got.trades())) {
                    add(mismatches, scope, 0, "TRADES", want.symbol() + " " + want.trades().size(),
                            got.symbol() + " " + got.trades().size());
                }
                left++;
                right++;
            } else if (order < 0) {
                add(mismatches, scope, 0, "BOOK", want.symbol(), "");
                left++;
            } else {
                add(mismatches, scope, 0, "BOOK", "", got.symbol());
                right++;
            }
        }
    }

    private static String key(Position position) {
        return position.accountId() + " " + position.symbol();
    }

    private static void add(
            List<SnapshotMismatch> mismatches,
            String scope,
            long index,
            String field,
            String expected,
            String actual
    ) {
        if (mismatches.size() >= MAX_MISMATCHES) {
            return;
        }
        mismatches.add(new SnapshotMismatch(scope, index, field, expected, actual));
    }
}
