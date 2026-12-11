package exchange.api.dto;

/**
 * The unmarshall cursor. {@code command} is the last line that agreed with the object on
 * the ring. A later rejection leaves that command in place and sets {@code lastReject}.
 * Counts are for the life of the process. This read does not enter the input ring.
 */
public record UnmarshalDto(
        long decoded,
        long rejected,
        long malformed,
        String lastReject,
        String lastRejectDetail,
        long lastRejectIndex,
        DecodedCommandDto command
) {
}
