package exchange.api.dto;

import java.util.List;

/** The retained journal window. {@code chain} is the CRC-32 link of the newest line, as eight hex digits. */
public record JournalDto(
        int capacity,
        long appended,
        int retained,
        long dropped,
        int pending,
        String chain,
        List<JournalEntryDto> entries
) {
}
