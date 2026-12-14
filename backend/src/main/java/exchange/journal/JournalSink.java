package exchange.journal;

/**
 * A place the business-logic thread puts a sealed record after the book has
 * changed. A fault means later commands must not be appended: the file and
 * the book would diverge.
 */
public interface JournalSink {
    void append(JournalRecord record);

    boolean faulted();

    void noteFault(Throwable failure);
}
