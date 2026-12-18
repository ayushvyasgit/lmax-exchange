package exchange.journal;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;

/**
 * Canonical text of one journal command. The line is ASCII whenever the command is, and a
 * length prefix keeps spaces inside a symbol or a client order id from shifting the next field.
 * {@code -} is a null field. An empty string is {@code 0:}. A self-trade mode other than
 * {@link SelfTradeMode#ALLOW} is a trailing token. A line written before that token still
 * decodes, and it allows the trade. Replay decodes the line; it does not trust a side copy
 * of the command.
 */
public final class JournalCodec {
    public static final int MAX_FIELD = 4_096;

    private JournalCodec() {
    }

    public static String encodeEnter(NewOrder order) {
        if (order == null) {
            throw new IllegalArgumentException("order is required");
        }
        if (order.side() == null || order.type() == null || order.timeInForce() == null) {
            throw new IllegalArgumentException("side, type, and time in force are required");
        }
        StringBuilder line = new StringBuilder(96);
        line.append("ENTER ");
        appendField(line, order.symbol());
        line.append(' ').append(order.side().name());
        line.append(' ').append(order.type().name());
        line.append(' ').append(order.timeInForce().name());
        line.append(' ');
        if (order.priceTicks() == null) {
            line.append('-');
        } else {
            line.append(order.priceTicks().longValue());
        }
        line.append(' ').append(order.quantity());
        line.append(' ');
        appendField(line, order.clientOrderId());
        line.append(' ');
        appendField(line, order.accountId());
        if (order.prevention() != SelfTradeMode.ALLOW) {
            line.append(' ').append(order.prevention().name());
        }
        return line.toString();
    }

    public static String encodeCancel(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        return "CANCEL " + orderId;
    }

    public static Command decode(String line) {
        if (line == null || line.isEmpty()) {
            throw new JournalFormatException("line is empty");
        }
        Cursor cursor = new Cursor(line);
        String kind = cursor.token();
        if (kind.equals("CANCEL")) {
            cursor.space();
            long orderId = parseCanonicalLong(cursor.token());
            if (orderId <= 0) {
                throw new JournalFormatException("order id must be positive");
            }
            cursor.expectEnd();
            return new Command(JournalKind.CANCEL, null, orderId);
        }
        if (!kind.equals("ENTER")) {
            throw new JournalFormatException("unknown journal kind");
        }
        cursor.space();
        String symbol = cursor.field();
        cursor.space();
        Side side = enumOf(Side.class, cursor.token());
        cursor.space();
        OrderType type = enumOf(OrderType.class, cursor.token());
        cursor.space();
        TimeInForce timeInForce = enumOf(TimeInForce.class, cursor.token());
        cursor.space();
        Long priceTicks = parsePrice(cursor.token());
        cursor.space();
        long quantity = parseCanonicalLong(cursor.token());
        cursor.space();
        String clientOrderId = cursor.field();
        cursor.space();
        String accountId = cursor.field();
        SelfTradeMode prevention = SelfTradeMode.ALLOW;
        if (!cursor.exhausted()) {
            cursor.space();
            prevention = enumOf(SelfTradeMode.class, cursor.token());
        }
        cursor.expectEnd();
        NewOrder order = new NewOrder(
                symbol, side, type, timeInForce, priceTicks, quantity, clientOrderId, accountId, prevention
        );
        return new Command(JournalKind.ENTER, order, 0L);
    }

    private static void appendField(StringBuilder line, String value) {
        if (value == null) {
            line.append('-');
            return;
        }
        if (value.length() > MAX_FIELD) {
            throw new IllegalArgumentException("journal field is too long");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("journal field contains a line break");
        }
        line.append(value.length()).append(':').append(value);
    }

    private static Long parsePrice(String token) {
        if (token.equals("-")) {
            return null;
        }
        return parseCanonicalLong(token);
    }

    private static long parseCanonicalLong(String token) {
        if (token.isEmpty() || token.equals("-") || token.indexOf('+') >= 0) {
            throw new JournalFormatException("number is not canonical");
        }
        int digits = token.charAt(0) == '-' ? 1 : 0;
        if (digits == token.length()) {
            throw new JournalFormatException("number is not canonical");
        }
        if (token.charAt(digits) == '0' && token.length() - digits > 1) {
            throw new JournalFormatException("number has a leading zero");
        }
        if (token.equals("-0")) {
            throw new JournalFormatException("number is not canonical");
        }
        try {
            return Long.parseLong(token);
        } catch (NumberFormatException ex) {
            throw new JournalFormatException("number is not canonical");
        }
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String token) {
        try {
            return Enum.valueOf(type, token);
        } catch (IllegalArgumentException ex) {
            throw new JournalFormatException("unknown " + type.getSimpleName());
        }
    }

    private static final class Cursor {
        private final String line;
        private int index;

        private Cursor(String line) {
            this.line = line;
        }

        private String token() {
            int start = index;
            while (index < line.length() && line.charAt(index) != ' ') {
                index++;
            }
            if (start == index) {
                throw new JournalFormatException("expected a token");
            }
            return line.substring(start, index);
        }

        private void space() {
            if (index >= line.length() || line.charAt(index) != ' ') {
                throw new JournalFormatException("expected a space");
            }
            index++;
        }

        private void expectEnd() {
            if (index != line.length()) {
                throw new JournalFormatException("trailing input");
            }
        }

        private boolean exhausted() {
            return index >= line.length();
        }

        private String field() {
            if (index >= line.length()) {
                throw new JournalFormatException("expected a field");
            }
            if (line.charAt(index) == '-' && (index + 1 == line.length() || line.charAt(index + 1) == ' ')) {
                index++;
                return null;
            }
            int start = index;
            if (line.charAt(index) < '0' || line.charAt(index) > '9') {
                throw new JournalFormatException("expected a length");
            }
            while (index < line.length() && line.charAt(index) >= '0' && line.charAt(index) <= '9') {
                index++;
            }
            String digits = line.substring(start, index);
            if (digits.length() > 1 && digits.charAt(0) == '0') {
                throw new JournalFormatException("length has a leading zero");
            }
            if (index >= line.length() || line.charAt(index) != ':') {
                throw new JournalFormatException("expected a colon");
            }
            int length;
            try {
                length = Integer.parseInt(digits);
            } catch (NumberFormatException ex) {
                throw new JournalFormatException("length is too large");
            }
            if (length > MAX_FIELD) {
                throw new JournalFormatException("field is too long");
            }
            index++;
            if (index + length > line.length()) {
                throw new JournalFormatException("field is truncated");
            }
            String value = line.substring(index, index + length);
            index += length;
            return value;
        }
    }

    /** A decoded command. {@code order} is set for an enter. {@code cancelOrderId} is set for a cancel. */
    public record Command(JournalKind kind, NewOrder order, long cancelOrderId) {
        public Command {
            if (kind == null) {
                throw new IllegalArgumentException("kind is required");
            }
            if (kind == JournalKind.ENTER && order == null) {
                throw new IllegalArgumentException("enter needs an order");
            }
            if (kind == JournalKind.CANCEL && (order != null || cancelOrderId <= 0)) {
                throw new IllegalArgumentException("cancel needs an order id");
            }
        }
    }
}
