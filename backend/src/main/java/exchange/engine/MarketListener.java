package exchange.engine;

/**
 * Called on the business-logic thread after a command has changed the book.
 * The listener must not submit or cancel, and it must not block on socket IO.
 */
@FunctionalInterface
public interface MarketListener {
    MarketListener NONE = (engine, update) -> {
    };

    void onMarket(MatchingEngine engine, MarketUpdate update);
}
