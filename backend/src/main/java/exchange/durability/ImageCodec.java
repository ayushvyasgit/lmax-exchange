package exchange.durability;

import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Position;
import exchange.domain.RejectReason;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.domain.Trade;
import exchange.snapshot.BookImage;
import exchange.snapshot.SymbolBook;

import java.util.ArrayList;
import java.util.List;

/**
 * Text form of a {@link BookImage}. Prices stay integer ticks. A null price
 * or a null client order id is {@code -}. The prevention mode and the prevented
 * quantity follow the account. An older line that stops at the account allows
 * the trade and has prevented nothing. The image is what a restart installs;
 * the journal lines after it are applied on top.
 */
public final class ImageCodec {
    private ImageCodec() {
    }

    public static String encode(BookImage image) {
        if (image == null) {
            throw new DurableException("image is required");
        }
        StringBuilder text = new StringBuilder();
        text.append("IMAGE 1\n");
        text.append("CURSORS ")
                .append(image.nextOrderId()).append(' ')
                .append(image.nextTradeId()).append(' ')
                .append(image.nextSequence()).append('\n');
        for (Order order : image.orders()) {
            text.append("ORDER ").append(order.id()).append(' ');
            LineText.appendField(text, order.clientOrderId());
            text.append(' ');
            LineText.appendField(text, order.symbol());
            text.append(' ').append(order.side().name());
            text.append(' ').append(order.type().name());
            text.append(' ').append(order.timeInForce().name());
            text.append(' ');
            if (order.priceTicks() == null) {
                text.append('-');
            } else {
                text.append(order.priceTicks());
            }
            text.append(' ').append(order.quantity());
            text.append(' ').append(order.executedQuantity());
            text.append(' ').append(order.status().name());
            text.append(' ');
            if (order.rejectReason() == null) {
                text.append('-');
            } else {
                text.append(order.rejectReason().name());
            }
            text.append(' ').append(order.sequence()).append(' ');
            LineText.appendField(text, order.accountId());
            text.append(' ').append(order.prevention().name());
            text.append(' ').append(order.preventedQuantity());
            text.append('\n');
        }
        for (Position position : image.positions()) {
            text.append("POSITION ");
            LineText.appendField(text, position.accountId());
            text.append(' ');
            LineText.appendField(text, position.symbol());
            text.append(' ').append(position.netQuantity());
            text.append(' ').append(position.openCostTicks());
            text.append(' ').append(position.averagePriceTicks());
            text.append(' ').append(position.realizedPnlTicks());
            text.append(' ').append(position.buyQuantity());
            text.append(' ').append(position.sellQuantity());
            text.append(' ').append(position.tradeCount());
            text.append(' ').append(position.sequence());
            text.append('\n');
        }
        for (SymbolBook book : image.books()) {
            text.append("BOOK ");
            LineText.appendField(text, book.symbol());
            text.append(' ').append(book.sequence());
            text.append(' ').append(book.resting().size());
            for (long id : book.resting()) {
                text.append(' ').append(id);
            }
            text.append('\n');
            for (Trade trade : book.trades()) {
                text.append("TRADE ").append(trade.tradeId()).append(' ');
                LineText.appendField(text, trade.symbol());
                text.append(' ').append(trade.priceTicks());
                text.append(' ').append(trade.quantity());
                text.append(' ').append(trade.aggressorOrderId());
                text.append(' ').append(trade.restingOrderId());
                text.append(' ').append(trade.aggressorSide().name());
                text.append(' ').append(trade.sequence());
                text.append('\n');
            }
        }
        text.append("END\n");
        return text.toString();
    }

    public static BookImage decode(String text) {
        if (text == null || text.isEmpty()) {
            throw new DurableException("image is empty");
        }
        String[] lines = text.split("\n", -1);
        if (lines.length < 3 || !lines[0].equals("IMAGE 1")) {
            throw new DurableException("unknown image header");
        }
        int cursor = 1;
        if (lines[lines.length - 1].isEmpty()) {
            lines = trimTrailing(lines);
        }
        if (!lines[lines.length - 1].equals("END")) {
            throw new DurableException("image is torn");
        }
        long[] cursors = cursors(lines[cursor++]);
        List<Order> orders = new ArrayList<>();
        List<Position> positions = new ArrayList<>();
        List<SymbolBook> books = new ArrayList<>();
        List<Long> resting = null;
        List<Trade> trades = null;
        String bookSymbol = null;
        long bookSequence = 0;
        while (cursor < lines.length - 1) {
            String line = lines[cursor++];
            if (line.isEmpty()) {
                throw new DurableException("image line is blank");
            }
            if (line.startsWith("BOOK ")) {
                if (resting != null) {
                    books.add(new SymbolBook(bookSymbol, bookSequence, resting, trades));
                }
                BookHead head = book(line);
                bookSymbol = head.symbol;
                bookSequence = head.sequence;
                resting = head.resting;
                trades = new ArrayList<>();
            } else if (line.startsWith("TRADE ")) {
                if (trades == null) {
                    throw new DurableException("trade is outside a book");
                }
                trades.add(trade(line));
            } else if (line.startsWith("ORDER ")) {
                if (resting != null) {
                    throw new DurableException("order follows a book");
                }
                orders.add(order(line));
            } else if (line.startsWith("POSITION ")) {
                if (resting != null) {
                    throw new DurableException("position follows a book");
                }
                positions.add(position(line));
            } else {
                throw new DurableException("unknown image line");
            }
        }
        if (resting != null) {
            books.add(new SymbolBook(bookSymbol, bookSequence, resting, trades));
        }
        try {
            return new BookImage(cursors[0], cursors[1], cursors[2], orders, positions, books);
        } catch (RuntimeException ex) {
            throw new DurableException("image is not a book");
        }
    }

    private static String[] trimTrailing(String[] lines) {
        String[] trimmed = new String[lines.length - 1];
        System.arraycopy(lines, 0, trimmed, 0, trimmed.length);
        return trimmed;
    }

    private static long[] cursors(String line) {
        LineText.Cursor cursor = new LineText.Cursor(line);
        if (!cursor.token().equals("CURSORS")) {
            throw new DurableException("expected cursors");
        }
        cursor.space();
        long nextOrder = positive(cursor.number(), "next order id");
        cursor.space();
        long nextTrade = positive(cursor.number(), "next trade id");
        cursor.space();
        long nextSequence = positive(cursor.number(), "next sequence");
        cursor.expectEnd();
        return new long[] {nextOrder, nextTrade, nextSequence};
    }

    private static Order order(String line) {
        LineText.Cursor cursor = new LineText.Cursor(line);
        if (!cursor.token().equals("ORDER")) {
            throw new DurableException("expected an order");
        }
        cursor.space();
        long id = positive(cursor.number(), "order id");
        cursor.space();
        String clientOrderId = cursor.field();
        cursor.space();
        String symbol = required(cursor.field(), "symbol");
        cursor.space();
        Side side = word(Side.class, cursor.word());
        cursor.space();
        OrderType type = word(OrderType.class, cursor.word());
        cursor.space();
        TimeInForce timeInForce = word(TimeInForce.class, cursor.word());
        cursor.space();
        Long price = price(cursor.token());
        cursor.space();
        long quantity = positive(cursor.number(), "quantity");
        cursor.space();
        long executed = cursor.number();
        if (executed < 0) {
            throw new DurableException("executed quantity must not be negative");
        }
        cursor.space();
        OrderStatus status = word(OrderStatus.class, cursor.word());
        cursor.space();
        RejectReason reject = reject(cursor.token());
        cursor.space();
        long sequence = positive(cursor.number(), "sequence");
        cursor.space();
        String account = required(cursor.field(), "account");
        SelfTradeMode prevention = SelfTradeMode.ALLOW;
        long prevented = 0;
        if (!cursor.exhausted()) {
            cursor.space();
            prevention = word(SelfTradeMode.class, cursor.word());
            cursor.space();
            prevented = nonNegative(cursor.number(), "prevented quantity");
        }
        cursor.expectEnd();
        try {
            return new Order(
                    id, clientOrderId, symbol, side, type, timeInForce, price,
                    quantity, executed, status, reject, sequence, account, prevention, prevented
            );
        } catch (RuntimeException ex) {
            throw new DurableException("order " + id + " is not valid");
        }
    }

    private static Position position(String line) {
        LineText.Cursor cursor = new LineText.Cursor(line);
        if (!cursor.token().equals("POSITION")) {
            throw new DurableException("expected a position");
        }
        cursor.space();
        String account = required(cursor.field(), "account");
        cursor.space();
        String symbol = required(cursor.field(), "symbol");
        cursor.space();
        long net = cursor.number();
        cursor.space();
        long openCost = nonNegative(cursor.number(), "open cost");
        cursor.space();
        long average = nonNegative(cursor.number(), "average price");
        cursor.space();
        long realized = cursor.number();
        cursor.space();
        long buy = nonNegative(cursor.number(), "buy quantity");
        cursor.space();
        long sell = nonNegative(cursor.number(), "sell quantity");
        cursor.space();
        long tradeCount = nonNegative(cursor.number(), "trade count");
        if (tradeCount > Integer.MAX_VALUE) {
            throw new DurableException("trade count is too large");
        }
        cursor.space();
        long sequence = nonNegative(cursor.number(), "sequence");
        cursor.expectEnd();
        try {
            return new Position(account, symbol, net, openCost, average, realized, buy, sell, (int) tradeCount, sequence);
        } catch (RuntimeException ex) {
            throw new DurableException("position is not valid");
        }
    }

    private static BookHead book(String line) {
        LineText.Cursor cursor = new LineText.Cursor(line);
        if (!cursor.token().equals("BOOK")) {
            throw new DurableException("expected a book");
        }
        cursor.space();
        String symbol = required(cursor.field(), "symbol");
        cursor.space();
        long sequence = nonNegative(cursor.number(), "book sequence");
        cursor.space();
        long count = nonNegative(cursor.number(), "resting count");
        if (count > 1_000_000) {
            throw new DurableException("resting count is too large");
        }
        List<Long> resting = new ArrayList<>((int) count);
        for (long i = 0; i < count; i++) {
            cursor.space();
            resting.add(positive(cursor.number(), "resting id"));
        }
        cursor.expectEnd();
        return new BookHead(symbol, sequence, resting);
    }

    private static Trade trade(String line) {
        LineText.Cursor cursor = new LineText.Cursor(line);
        if (!cursor.token().equals("TRADE")) {
            throw new DurableException("expected a trade");
        }
        cursor.space();
        long tradeId = positive(cursor.number(), "trade id");
        cursor.space();
        String symbol = required(cursor.field(), "symbol");
        cursor.space();
        long price = positive(cursor.number(), "price");
        cursor.space();
        long quantity = positive(cursor.number(), "quantity");
        cursor.space();
        long aggressor = positive(cursor.number(), "aggressor");
        cursor.space();
        long resting = positive(cursor.number(), "resting order");
        cursor.space();
        Side side = word(Side.class, cursor.word());
        cursor.space();
        long sequence = positive(cursor.number(), "sequence");
        cursor.expectEnd();
        try {
            return new Trade(tradeId, symbol, price, quantity, aggressor, resting, side, sequence);
        } catch (RuntimeException ex) {
            throw new DurableException("trade " + tradeId + " is not valid");
        }
    }

    private static Long price(String token) {
        if (token.equals("-")) {
            return null;
        }
        long value;
        try {
            if (token.length() > 1 && token.charAt(0) == '0') {
                throw new DurableException("number has a leading zero");
            }
            value = Long.parseLong(token);
        } catch (NumberFormatException ex) {
            throw new DurableException("number is not canonical");
        }
        if (value <= 0) {
            throw new DurableException("price must be positive");
        }
        return value;
    }

    private static RejectReason reject(String token) {
        if (token.equals("-")) {
            return null;
        }
        try {
            return RejectReason.valueOf(token);
        } catch (IllegalArgumentException ex) {
            throw new DurableException("unknown reject reason");
        }
    }

    private static <E extends Enum<E>> E word(Class<E> type, String token) {
        try {
            return Enum.valueOf(type, token);
        } catch (IllegalArgumentException ex) {
            throw new DurableException("unknown " + type.getSimpleName());
        }
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new DurableException(name + " is required");
        }
        return value;
    }

    private static long positive(long value, String name) {
        if (value <= 0) {
            throw new DurableException(name + " must be positive");
        }
        return value;
    }

    private static long nonNegative(long value, String name) {
        if (value < 0) {
            throw new DurableException(name + " must not be negative");
        }
        return value;
    }

    private record BookHead(String symbol, long sequence, List<Long> resting) {
    }
}
