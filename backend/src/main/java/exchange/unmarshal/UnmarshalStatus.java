package exchange.unmarshal;

/**
 * How many confirmed lines have been decoded, and the last command the book was given.
 * {@code command} stays on the previous accept when a later line is rejected, so a poll can
 * still show that command beside the replica line. The business-logic thread publishes the
 * value. A reader does not enter the input ring.
 */
public record UnmarshalStatus(
        long decoded,
        long rejected,
        long malformed,
        UnmarshalReject lastReject,
        String lastRejectDetail,
        long lastRejectIndex,
        DecodedCommand command
) {
    public UnmarshalStatus {
        if (decoded < 0 || rejected < 0 || malformed < 0 || lastRejectIndex < 0) {
            throw new IllegalArgumentException("unmarshal counts must be non-negative");
        }
        if (malformed > rejected) {
            throw new IllegalArgumentException("malformed count exceeds rejected");
        }
        if (rejected == 0 && lastReject != null) {
            throw new IllegalArgumentException("a reject needs a count");
        }
        if (rejected > 0 && (lastReject == null || lastRejectIndex <= 0)) {
            throw new IllegalArgumentException("a reject needs a reason and an index");
        }
        if (lastRejectDetail != null && lastRejectDetail.isBlank()) {
            throw new IllegalArgumentException("reject detail must not be blank");
        }
    }

    public static UnmarshalStatus empty() {
        return new UnmarshalStatus(0L, 0L, 0L, null, null, 0L, null);
    }
}
