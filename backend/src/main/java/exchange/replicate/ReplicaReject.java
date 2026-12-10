package exchange.replicate;

/** Why a replica refused a frame. The primary log does not keep a refused line. */
public enum ReplicaReject {
    /** The index skipped past the next confirmed record. */
    GAP,
    /** The previous checksum is not the replica's current link. */
    LINK,
    /** The claimed checksum does not match the bytes. */
    CHECKSUM,
    /** This index was already confirmed. */
    DUPLICATE,
    /** The line is empty, broken, or longer than the replica accepts. */
    MALFORMED,
    /** The replicator stopped before this frame was confirmed. */
    CLOSED,
    /** The replica thread failed while checking the frame. */
    FAULT
}
