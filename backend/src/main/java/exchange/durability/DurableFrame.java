package exchange.durability;

import exchange.journal.JournalChain;
import exchange.journal.JournalCodec;
import exchange.journal.JournalKind;
import exchange.journal.JournalOutcome;
import exchange.journal.JournalRecord;

import java.util.ArrayList;
import java.util.List;

/**
 * One sealed journal record as a single text line. The command is the same
 * line {@link JournalCodec} already writes, stored as a length-prefixed field.
 * The checksum covers that command, not the outcome and not this frame.
 * An open record is not a frame: only a sealed line is durable.
 */
public final class DurableFrame {
    public static final int MAX_FRAME = 65_536;
    public static final int MAX_TRADES = 10_000;

    private DurableFrame() {
    }

    public static String encode(JournalRecord record) {
        if (record == null) {
            throw new DurableException("record is required");
        }
        if (record.open()) {
            throw new DurableException("an open record is not durable");
        }
        StringBuilder frame = new StringBuilder(record.line().length() + 64);
        frame.append("J1 ");
        frame.append(record.index()).append(' ');
        frame.append(record.ringSequence()).append(' ');
        frame.append(JournalChain.hex(record.previousChain())).append(' ');
        frame.append(JournalChain.hex(record.chain())).append(' ');
        LineText.appendField(frame, record.line());
        frame.append(' ');
        appendOutcome(frame, record.outcome());
        if (frame.length() > MAX_FRAME || frame.indexOf("\n") >= 0 || frame.indexOf("\r") >= 0) {
            throw new DurableException("frame is too long");
        }
        return frame.toString();
    }

    public static JournalRecord decode(String frame) {
        if (frame == null || frame.isEmpty() || frame.length() > MAX_FRAME) {
            throw new DurableException("frame is empty");
        }
        if (frame.indexOf('\n') >= 0 || frame.indexOf('\r') >= 0) {
            throw new DurableException("frame contains a line break");
        }
        LineText.Cursor cursor = new LineText.Cursor(frame);
        if (!cursor.token().equals("J1")) {
            throw new DurableException("unknown frame");
        }
        cursor.space();
        long index = positive(cursor.number(), "index");
        cursor.space();
        long ringSequence = cursor.number();
        if (ringSequence < 0) {
            throw new DurableException("ring sequence must be non-negative");
        }
        cursor.space();
        int previous = cursor.hex();
        cursor.space();
        int chain = cursor.hex();
        cursor.space();
        String line = cursor.field();
        if (line == null || line.isBlank()) {
            throw new DurableException("line is required");
        }
        cursor.space();
        JournalOutcome outcome = outcome(cursor);
        cursor.expectEnd();
        int linked = JournalChain.link(previous, line);
        if (linked != chain) {
            throw new DurableException(
                    "checksum " + JournalChain.hex(chain) + " does not match " + JournalChain.hex(linked)
            );
        }
        JournalCodec.Command command;
        try {
            command = JournalCodec.decode(line);
        } catch (RuntimeException ex) {
            throw new DurableException("line is not a command");
        }
        if (command.kind() == JournalKind.ENTER && command.order() == null) {
            throw new DurableException("enter line has no order");
        }
        return new JournalRecord(
                index,
                ringSequence,
                previous,
                chain,
                line,
                command.kind(),
                command.order(),
                command.cancelOrderId(),
                outcome
        );
    }

    private static void appendOutcome(StringBuilder frame, JournalOutcome outcome) {
        if (outcome.applied()) {
            frame.append("APPLIED ");
            frame.append(outcome.orderId()).append(' ');
            frame.append(outcome.status()).append(' ');
            frame.append(outcome.engineSequence()).append(' ');
            LineText.appendField(frame, outcome.symbol());
            frame.append(' ');
            if (outcome.rejectReason() == null) {
                frame.append('-');
            } else {
                frame.append(outcome.rejectReason());
            }
            frame.append(' ').append(outcome.tradeIds().size());
            for (Long tradeId : outcome.tradeIds()) {
                frame.append(' ').append(tradeId);
            }
            return;
        }
        frame.append("FAULT ");
        frame.append(outcome.fault()).append(' ');
        LineText.appendField(frame, outcome.faultMessage());
    }

    private static JournalOutcome outcome(LineText.Cursor cursor) {
        String kind = cursor.token();
        cursor.space();
        if (kind.equals("FAULT")) {
            String fault = cursor.word();
            cursor.space();
            return JournalOutcome.failed(fault, cursor.field());
        }
        if (!kind.equals("APPLIED")) {
            throw new DurableException("unknown outcome");
        }
        long orderId = positive(cursor.number(), "order id");
        cursor.space();
        String status = cursor.word();
        cursor.space();
        long engineSequence = positive(cursor.number(), "engine sequence");
        cursor.space();
        String symbol = cursor.field();
        cursor.space();
        String reject = reject(cursor.token());
        cursor.space();
        long count = cursor.number();
        if (count < 0 || count > MAX_TRADES) {
            throw new DurableException("trade count is out of range");
        }
        List<Long> tradeIds = new ArrayList<>((int) count);
        for (long i = 0; i < count; i++) {
            cursor.space();
            tradeIds.add(positive(cursor.number(), "trade id"));
        }
        return JournalOutcome.applied(orderId, status, engineSequence, tradeIds, reject, symbol);
    }

    private static String reject(String token) {
        if (token.equals("-")) {
            return null;
        }
        if (token.isEmpty() || token.charAt(0) < 'A' || token.charAt(0) > 'Z') {
            throw new DurableException("expected a reject reason");
        }
        for (int i = 1; i < token.length(); i++) {
            char c = token.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
            if (!ok) {
                throw new DurableException("expected a reject reason");
            }
        }
        return token;
    }

    private static long positive(long value, String name) {
        if (value <= 0) {
            throw new DurableException(name + " must be positive");
        }
        return value;
    }
}
