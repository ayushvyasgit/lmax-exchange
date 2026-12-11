package exchange.unmarshal;

import exchange.domain.NewOrder;
import exchange.journal.JournalKind;

/**
 * A command recovered from one confirmed journal line. The matching engine applies this
 * value, not the object the producer left on the input ring. {@code order} is set for an
 * enter. {@code cancelOrderId} is set for a cancel. {@code line} is the bytes that were decoded.
 */
public record DecodedCommand(
        long index,
        JournalKind kind,
        NewOrder order,
        long cancelOrderId,
        String line
) {
    public DecodedCommand {
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        if (kind == null) {
            throw new IllegalArgumentException("kind is required");
        }
        if (line == null || line.isBlank()) {
            throw new IllegalArgumentException("line is required");
        }
        if (kind == JournalKind.ENTER) {
            if (order == null) {
                throw new IllegalArgumentException("enter needs an order");
            }
            if (cancelOrderId != 0) {
                throw new IllegalArgumentException("enter has no cancel id");
            }
        } else if (order != null || cancelOrderId <= 0) {
            throw new IllegalArgumentException("cancel needs an order id");
        }
    }
}
