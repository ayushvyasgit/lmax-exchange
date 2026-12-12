package exchange.output;

import exchange.domain.Instrument;
import exchange.domain.Position;

/**
 * A position captured with the mark that was on the book when the command
 * applied. The marshaller formats this later and does not read the book again,
 * so a later trade cannot change the mark on this message.
 */
public record QuotedPosition(Position position, Instrument instrument, Long markTicks) {
    public QuotedPosition {
        if (position == null) {
            throw new IllegalArgumentException("position is required");
        }
        if (instrument == null) {
            throw new IllegalArgumentException("instrument is required");
        }
        if (!position.symbol().equals(instrument.symbol())) {
            throw new IllegalArgumentException("position symbol does not match the instrument");
        }
        if (markTicks != null && markTicks <= 0) {
            throw new IllegalArgumentException("mark must be positive");
        }
    }
}
