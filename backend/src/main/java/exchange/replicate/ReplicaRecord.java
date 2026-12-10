package exchange.replicate;

/**
 * A line the replica has confirmed. {@code bytes} is the UTF-8 length of the line,
 * which is what the checksum covers.
 */
public record ReplicaRecord(
        long index,
        long ringSequence,
        int previousChain,
        int chain,
        String line,
        int bytes
) {
    public ReplicaRecord {
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        if (ringSequence < 0) {
            throw new IllegalArgumentException("ring sequence must be non-negative");
        }
        if (line == null || line.isBlank()) {
            throw new IllegalArgumentException("line is required");
        }
        if (bytes <= 0 || bytes < line.length()) {
            throw new IllegalArgumentException("byte length is shorter than the line");
        }
    }
}
