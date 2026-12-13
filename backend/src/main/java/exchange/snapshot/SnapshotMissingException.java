package exchange.snapshot;

/** The requested snapshot has fallen out of the retained ring, or it was never taken. */
public final class SnapshotMissingException extends RuntimeException {
    private final long snapshotId;

    public SnapshotMissingException(long snapshotId) {
        super("snapshot " + snapshotId + " is not retained");
        this.snapshotId = snapshotId;
    }

    public long snapshotId() {
        return snapshotId;
    }
}
