package exchange.api.dto;

import java.util.List;

/**
 * A replay of the journal into a fresh engine. {@code complete} is false when the retained
 * window is not the whole sealed log, and in that case nothing was applied to the fresh engine.
 */
public record ReplayDto(
        long appended,
        int retained,
        long dropped,
        int pending,
        boolean chainValid,
        boolean complete,
        int compared,
        int matched,
        List<ReplayMismatchDto> mismatches
) {
}
