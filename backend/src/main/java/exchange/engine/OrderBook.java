package exchange.engine;

import exchange.domain.DepthLevel;
import exchange.domain.DepthSnapshot;
import exchange.domain.Instrument;
import exchange.domain.Order;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.Trade;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * One instrument's bids and asks. Bids are ordered best (highest) first.
 * Asks are ordered best (lowest) first. The book does not assign ids; the engine does.
 */
final class OrderBook {
    /** Prints kept on the tape. Older prints fall off the front. A snapshot copies this window. */
    public static final int MAX_TRADES = 200;

    private final Instrument instrument;
    private final NavigableMap<Long, PriceLevel> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, PriceLevel> asks = new TreeMap<>();
    private final ArrayDeque<Trade> trades = new ArrayDeque<>();
    private long sequence;

    OrderBook(Instrument instrument) {
        this.instrument = instrument;
    }

    String symbol() {
        return instrument.symbol();
    }

    long sequence() {
        return sequence;
    }

    void noteSequence(long sequence) {
        if (sequence < this.sequence) {
            throw new IllegalArgumentException("book sequence moved backwards");
        }
        this.sequence = sequence;
    }

    DepthSnapshot depth(int levels) {
        if (levels <= 0) {
            throw new IllegalArgumentException("depth must be positive");
        }
        return new DepthSnapshot(instrument.symbol(), sequence, top(bids, levels), top(asks, levels));
    }

    /** Resting order ids, best price first on each side, oldest order first within a price. Bids, then asks. */
    List<Long> restingIds() {
        List<Long> ids = new ArrayList<>();
        collect(bids, ids);
        collect(asks, ids);
        return List.copyOf(ids);
    }

    /** Oldest print first. {@link #recentTrades} is the same window, newest first. */
    List<Trade> tradesOldestFirst() {
        return List.copyOf(trades);
    }

    /**
     * Loads a captured book. The tape is copied oldest first and the resting orders
     * join in the given order, which is price-time order. The book must be empty.
     */
    void restore(long sequence, List<Trade> prints, List<Order> resting) {
        if (this.sequence != 0 || !trades.isEmpty() || !bids.isEmpty() || !asks.isEmpty()) {
            throw new IllegalStateException("order book is not empty");
        }
        noteSequence(sequence);
        for (Trade trade : prints) {
            if (!instrument.symbol().equals(trade.symbol())) {
                throw new IllegalArgumentException("trade is for " + trade.symbol());
            }
            recordTrade(trade);
        }
        for (Order order : resting) {
            rest(order);
        }
    }

    List<Trade> recentTrades(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        int size = Math.min(limit, trades.size());
        Trade[] all = trades.toArray(Trade[]::new);
        List<Trade> newestFirst = new ArrayList<>(size);
        for (int index = all.length - 1; index >= all.length - size; index--) {
            newestFirst.add(all[index]);
        }
        return List.copyOf(newestFirst);
    }

    void recordTrade(Trade trade) {
        trades.addLast(trade);
        while (trades.size() > MAX_TRADES) {
            trades.removeFirst();
        }
    }

    /**
     * Resting orders that this aggressor could reach, best price first and oldest
     * first within a price. The list is a snapshot. Later prevention walks it in order.
     */
    List<Order> crossingOrders(Order aggressor) {
        if (aggressor.leavesQuantity() <= 0) {
            return List.of();
        }
        List<Order> found = new ArrayList<>();
        for (PriceLevel level : opposite(aggressor.side()).values()) {
            if (!crosses(aggressor, level.priceTicks())) {
                break;
            }
            level.forEach(found::add);
        }
        return List.copyOf(found);
    }

    /** Replaces the head at the order's price. A fully prevented head is removed by the caller. */
    void replaceResting(Order previous, Order updated) {
        if (previous.priceTicks() == null) {
            throw new IllegalStateException("resting order has no price");
        }
        NavigableMap<Long, PriceLevel> book = sameSide(previous.side());
        PriceLevel level = book.get(previous.priceTicks());
        if (level == null || level.peek() == null || level.peek().id() != previous.id()) {
            throw new IllegalStateException("resting order is not at the head");
        }
        level.replaceHead(previous, updated);
        if (level.orderCount() == 0) {
            book.remove(previous.priceTicks());
        }
    }

    /**
     * Fill the aggressor against the best opposite level. The returned order is the updated
     * resting order, already removed from the level when it is fully filled.
     */
    Take take(Order aggressor) {
        if (aggressor.leavesQuantity() <= 0) {
            return null;
        }
        NavigableMap<Long, PriceLevel> book = opposite(aggressor.side());
        Map.Entry<Long, PriceLevel> best = book.firstEntry();
        if (best == null || !crosses(aggressor, best.getKey())) {
            return null;
        }
        PriceLevel level = best.getValue();
        Order resting = level.peek();
        long quantity = Math.min(aggressor.leavesQuantity(), resting.leavesQuantity());
        Order updated = resting.fill(quantity);
        level.replaceHead(resting, updated);
        if (level.orderCount() == 0) {
            book.remove(best.getKey());
        }
        return new Take(updated, quantity, resting.priceTicks());
    }

    void rest(Order order) {
        if (!order.isWorking() || order.type() != OrderType.LIMIT || order.priceTicks() == null) {
            throw new IllegalStateException("only a working limit order can rest");
        }
        PriceLevel level = sameSide(order.side()).computeIfAbsent(order.priceTicks(), PriceLevel::new);
        level.add(order);
    }

    boolean cancel(Order order) {
        if (order.priceTicks() == null) {
            return false;
        }
        NavigableMap<Long, PriceLevel> book = sameSide(order.side());
        PriceLevel level = book.get(order.priceTicks());
        if (level == null) {
            return false;
        }
        boolean removed = level.remove(order.id());
        if (level.orderCount() == 0) {
            book.remove(order.priceTicks());
        }
        return removed;
    }

    private NavigableMap<Long, PriceLevel> opposite(Side aggressorSide) {
        return aggressorSide == Side.BUY ? asks : bids;
    }

    private NavigableMap<Long, PriceLevel> sameSide(Side side) {
        return side == Side.BUY ? bids : asks;
    }

    private static boolean crosses(Order aggressor, long levelPrice) {
        if (aggressor.type() == OrderType.MARKET) {
            return true;
        }
        long limit = aggressor.priceTicks();
        if (aggressor.side() == Side.BUY) {
            return levelPrice <= limit;
        }
        return levelPrice >= limit;
    }

    private static void collect(NavigableMap<Long, PriceLevel> book, List<Long> ids) {
        for (PriceLevel level : book.values()) {
            level.forEach(order -> ids.add(order.id()));
        }
    }

    private static List<DepthLevel> top(NavigableMap<Long, PriceLevel> book, int levels) {
        List<DepthLevel> levelsOut = new ArrayList<>();
        for (PriceLevel level : book.values()) {
            if (levelsOut.size() == levels) {
                break;
            }
            levelsOut.add(new DepthLevel(level.priceTicks(), level.totalQuantity(), level.orderCount()));
        }
        return List.copyOf(levelsOut);
    }

    record Take(Order resting, long quantity, long priceTicks) {
    }
}
