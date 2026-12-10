package exchange.api.dto;

import java.util.List;

/**
 * The replica cursor beside the primary journal. {@code confirmedChain} and {@code primaryChain}
 * are CRC-32 links as eight hex digits. {@code entries} are the replica's own lines, newest first.
 */
public record ReplicationDto(
        boolean running,
        long confirmedIndex,
        String confirmedChain,
        long primaryAppended,
        String primaryChain,
        int pending,
        long lag,
        boolean inStep,
        boolean chainsEqual,
        boolean prefixMatches,
        boolean chainValid,
        long rejected,
        long abandoned,
        long dropped,
        int retained,
        String lastReject,
        String lastRejectDetail,
        long lastRejectIndex,
        long bytes,
        int capacity,
        List<ReplicaEntryDto> entries
) {
}
