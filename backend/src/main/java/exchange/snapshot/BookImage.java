package exchange.snapshot;

import exchange.domain.DepthLevel;
import exchange.domain.DepthSnapshot;
import exchange.domain.Order;
import exchange.domain.Position;
import exchange.domain.Side;
import exchange.domain.Trade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The book, the positions, and the id cursors at one moment.
 * Working orders are listed in the price-time order a restored book has to replay.
 * Terminal orders stay in the image so a client order id and a later cancel still mean
 * what they meant. The tape is only the window the book still holds.
 */
public record BookImage(
        long nextOrderId,
        long nextTradeId,
        long nextSequence,
        List<Order> orders,
        List<Position> positions,
        List<SymbolBook> books
) {
    public BookImage {
        if (nextOrderId <= 0 || nextTradeId <= 0 || nextSequence <= 0) {
            throw new IllegalArgumentException("cursors must be positive");
        }
        orders = List.copyOf(orders);
        positions = List.copyOf(positions);
        books = List.copyOf(books);
        validate(nextOrderId, nextTradeId, nextSequence, orders, positions, books);
    }

    public static BookImage empty() {
        return new BookImage(1, 1, 1, List.of(), List.of(), List.of());
    }

    public boolean isEmpty() {
        return equals(empty());
    }

    public int workingCount() {
        int count = 0;
        for (Order order : orders) {
            if (order.isWorking()) {
                count++;
            }
        }
        return count;
    }

    public int tradeCount() {
        int count = 0;
        for (SymbolBook book : books) {
            count += book.trades().size();
        }
        return count;
    }

    public Order order(long id) {
        for (Order order : orders) {
            if (order.id() == id) {
                return order;
            }
        }
        return null;
    }

    public SymbolBook book(String symbol) {
        if (symbol == null) {
            return null;
        }
        for (SymbolBook book : books) {
            if (book.symbol().equals(symbol)) {
                return book;
            }
        }
        return null;
    }

    /** Aggregated depth from the resting ids. Missing symbols are an empty book at sequence 0. */
    public DepthSnapshot depth(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        String canonical = symbol.trim();
        SymbolBook book = book(canonical);
        if (book == null) {
            return new DepthSnapshot(canonical, 0, List.of(), List.of());
        }
        Map<Long, Order> byId = index(orders);
        TreeMap<Long, long[]> bids = new TreeMap<>(Comparator.reverseOrder());
        TreeMap<Long, long[]> asks = new TreeMap<>();
        for (long id : book.resting()) {
            Order order = byId.get(id);
            TreeMap<Long, long[]> side = order.side() == Side.BUY ? bids : asks;
            long[] level = side.computeIfAbsent(order.priceTicks(), ignored -> new long[2]);
            level[0] += order.leavesQuantity();
            level[1] += 1;
        }
        return new DepthSnapshot(canonical, book.sequence(), levels(bids), levels(asks));
    }

    /** The newest retained print, or null when this symbol has none. */
    public Long lastTradePrice(String symbol) {
        SymbolBook book = book(symbol);
        if (book == null || book.trades().isEmpty()) {
            return null;
        }
        return book.trades().get(book.trades().size() - 1).priceTicks();
    }

    private static List<DepthLevel> levels(TreeMap<Long, long[]> side) {
        List<DepthLevel> out = new ArrayList<>(side.size());
        for (Map.Entry<Long, long[]> entry : side.entrySet()) {
            out.add(new DepthLevel(entry.getKey(), entry.getValue()[0], (int) entry.getValue()[1]));
        }
        return List.copyOf(out);
    }

    private static void validate(
            long nextOrderId,
            long nextTradeId,
            long nextSequence,
            List<Order> orders,
            List<Position> positions,
            List<SymbolBook> books
    ) {
        if (orders.isEmpty()) {
            if (nextOrderId != 1 || nextTradeId != 1 || nextSequence != 1 || !positions.isEmpty() || !books.isEmpty()) {
                throw new IllegalArgumentException("an empty book has cursors at the origin");
            }
            return;
        }
        long expectedId = 1;
        Map<Long, Order> byId = new HashMap<>();
        Map<String, Long> clientIds = new HashMap<>();
        long maxSequence = 0;
        for (Order order : orders) {
            if (order.id() != expectedId) {
                throw new IllegalArgumentException("order ids are not the contiguous sequence from 1");
            }
            expectedId++;
            if (order.id() >= nextOrderId) {
                throw new IllegalArgumentException("next order id is not ahead of order " + order.id());
            }
            if (order.sequence() >= nextSequence) {
                throw new IllegalArgumentException("next sequence is not ahead of order " + order.id());
            }
            maxSequence = Math.max(maxSequence, order.sequence());
            byId.put(order.id(), order);
            if (order.clientOrderId() != null) {
                String key = order.symbol() + '\0' + order.clientOrderId();
                Long previous = clientIds.put(key, order.id());
                if (previous != null) {
                    throw new IllegalArgumentException(
                            "client order id " + order.clientOrderId() + " is duplicated on " + order.symbol());
                }
            }
        }
        if (nextOrderId != orders.get(orders.size() - 1).id() + 1) {
            throw new IllegalArgumentException("next order id does not follow the last order");
        }

        Set<String> symbols = new HashSet<>();
        String previousSymbol = "";
        Set<Long> resting = new HashSet<>();
        Set<Long> tradeIds = new HashSet<>();
        long maxTradeId = 0;
        for (SymbolBook book : books) {
            if (!symbols.add(book.symbol())) {
                throw new IllegalArgumentException("duplicate book " + book.symbol());
            }
            if (book.symbol().compareTo(previousSymbol) <= 0) {
                throw new IllegalArgumentException("books are not in symbol order");
            }
            previousSymbol = book.symbol();
            if (book.sequence() >= nextSequence) {
                throw new IllegalArgumentException("next sequence is not ahead of " + book.symbol());
            }
            maxSequence = Math.max(maxSequence, book.sequence());
            Long previousBid = null;
            long previousBidId = 0;
            Long previousAsk = null;
            long previousAskId = 0;
            boolean asks = false;
            for (long id : book.resting()) {
                Order order = byId.get(id);
                if (order == null) {
                    throw new IllegalArgumentException("resting id " + id + " is not an order");
                }
                if (!order.symbol().equals(book.symbol())) {
                    throw new IllegalArgumentException("order " + id + " is resting on the wrong book");
                }
                if (!order.isWorking() || order.priceTicks() == null) {
                    throw new IllegalArgumentException("order " + id + " cannot rest");
                }
                if (!resting.add(id)) {
                    throw new IllegalArgumentException("order " + id + " rests twice");
                }
                if (order.side() == Side.BUY) {
                    if (asks) {
                        throw new IllegalArgumentException("a bid follows an ask on " + book.symbol());
                    }
                    if (previousBid != null && (order.priceTicks() > previousBid
                            || (order.priceTicks().equals(previousBid) && order.id() <= previousBidId))) {
                        throw new IllegalArgumentException("bids on " + book.symbol() + " are not in price-time order");
                    }
                    previousBid = order.priceTicks();
                    previousBidId = order.id();
                } else {
                    asks = true;
                    if (previousAsk != null && (order.priceTicks() < previousAsk
                            || (order.priceTicks().equals(previousAsk) && order.id() <= previousAskId))) {
                        throw new IllegalArgumentException("asks on " + book.symbol() + " are not in price-time order");
                    }
                    previousAsk = order.priceTicks();
                    previousAskId = order.id();
                }
            }
            boolean referenced = false;
            for (Order order : orders) {
                if (order.symbol().equals(book.symbol())) {
                    referenced = true;
                    if (book.sequence() < order.sequence()) {
                        throw new IllegalArgumentException("book sequence is behind order " + order.id());
                    }
                }
            }
            for (Trade trade : book.trades()) {
                if (!tradeIds.add(trade.tradeId())) {
                    throw new IllegalArgumentException("trade " + trade.tradeId() + " is on two books");
                }
                if (trade.tradeId() >= nextTradeId) {
                    throw new IllegalArgumentException("next trade id is not ahead of trade " + trade.tradeId());
                }
                if (trade.sequence() >= nextSequence) {
                    throw new IllegalArgumentException("next sequence is not ahead of trade " + trade.tradeId());
                }
                maxTradeId = Math.max(maxTradeId, trade.tradeId());
                requireTradeOrder(byId, trade.aggressorOrderId(), book.symbol());
                requireTradeOrder(byId, trade.restingOrderId(), book.symbol());
            }
            if (!referenced) {
                throw new IllegalArgumentException("book " + book.symbol() + " has no orders");
            }
        }
        for (Order order : orders) {
            if (!symbols.contains(order.symbol())) {
                throw new IllegalArgumentException("order " + order.id() + " has no book");
            }
            if (order.isWorking() && !resting.contains(order.id())) {
                throw new IllegalArgumentException("working order " + order.id() + " is not on the book");
            }
        }
        String previousPosition = "";
        for (Position position : positions) {
            String key = position.accountId() + '\0' + position.symbol();
            if (key.compareTo(previousPosition) <= 0) {
                throw new IllegalArgumentException("positions are not in account and symbol order");
            }
            previousPosition = key;
            if (!symbols.contains(position.symbol())) {
                throw new IllegalArgumentException("position " + position.symbol() + " has no book");
            }
            if (position.sequence() >= nextSequence) {
                throw new IllegalArgumentException("next sequence is not ahead of the position");
            }
            maxSequence = Math.max(maxSequence, position.sequence());
        }
        if (maxSequence >= nextSequence) {
            throw new IllegalArgumentException("next sequence is not ahead of the book");
        }
        if (maxTradeId >= nextTradeId) {
            throw new IllegalArgumentException("next trade id is not ahead of the tape");
        }
    }

    private static void requireTradeOrder(Map<Long, Order> byId, long orderId, String symbol) {
        Order order = byId.get(orderId);
        if (order == null || !order.symbol().equals(symbol)) {
            throw new IllegalArgumentException("trade names an order that is not on " + symbol);
        }
    }

    private static Map<Long, Order> index(List<Order> orders) {
        Map<Long, Order> byId = new HashMap<>();
        for (Order order : orders) {
            byId.put(order.id(), order);
        }
        return byId;
    }
}
