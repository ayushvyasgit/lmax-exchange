package exchange.journal;

/** A command the journal can replay. Reads never appear here. */
public enum JournalKind {
    ENTER,
    CANCEL
}
