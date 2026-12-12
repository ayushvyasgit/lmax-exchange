package exchange.output;

import exchange.domain.DepthSnapshot;
import exchange.domain.Instrument;
import exchange.domain.Mark;
import exchange.domain.Position;
import exchange.domain.Trade;
import exchange.engine.MatchingEngine;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads marks on the business-logic thread. The output processor must not call
 * this: the book may already have moved.
 */
public final class Quotes {
    private Quotes() {
    }

    public static List<QuotedPosition> of(MatchingEngine engine, List<Position> positions) {
        if (engine == null) {
            throw new IllegalArgumentException("engine is required");
        }
        if (positions == null || positions.isEmpty()) {
            return List.of();
        }
        List<QuotedPosition> quoted = new ArrayList<>(positions.size());
        for (Position position : positions) {
            Instrument instrument = engine.requireInstrument(position.symbol());
            DepthSnapshot top = engine.depth(position.symbol(), 1);
            Long last = engine.trades(position.symbol(), 1).stream().findFirst().map(Trade::priceTicks).orElse(null);
            quoted.add(new QuotedPosition(position, instrument, Mark.price(top, last)));
        }
        return List.copyOf(quoted);
    }
}
