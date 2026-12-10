package exchange.api.dto;

/** One line stored on the replica. {@code checksum} is the CRC-32 link of that line. */
public record ReplicaEntryDto(long index, long ringSequence, String checksum, String line, int bytes) {
}
