package exchange.snapshot;

import exchange.domain.Trade;

import java.util.List;

/**
 * One instrument inside a book image. {@code resting} is the price-time queue:
 * bids best first, then asks best first, and the older order first at one price.
 * {@code trades} is the retained tape, oldest first. The cap matches the book.
 */
public record SymbolBook(String symbol, long sequence, List<Long> resting, List<Trade> trades) {
    public static final int MAX_TRADES = 200;

    public SymbolBook {
        if (symbol == null || symbol.isBlank() || !symbol.equals(symbol.trim())) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (sequence < 0) {
            throw new IllegalArgumentException("book sequence must not be negative");
        }
        resting = List.copyOf(resting);
        trades = List.copyOf(trades);
        if (trades.size() > MAX_TRADES) {
            throw new IllegalArgumentException("tape is longer than the book keeps");
        }
        long previousTrade = 0;
        for (Trade trade : trades) {
            if (!symbol.equals(trade.symbol())) {
                throw new IllegalArgumentException("trade " + trade.tradeId() + " is not on " + symbol);
            }
            if (trade.sequence() <= previousTrade) {
                throw new IllegalArgumentException("trades are not in sequence order");
            }
            if (trade.sequence() > sequence) {
                throw new IllegalArgumentException("trade " + trade.tradeId() + " is ahead of the book");
            }
            previousTrade = trade.sequence();
        }
        if ((!resting.isEmpty() || !trades.isEmpty()) && sequence == 0) {
            throw new IllegalArgumentException("a book with orders or trades has a sequence");
        }
    }
}
