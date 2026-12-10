package exchange.replicate;

import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.journal.Journal;
import exchange.journal.JournalRecord;

import java.util.Objects;

/**
 * Confirms the journal line on the replica thread before the match runs. Both the append and
 * this wait happen on the business-logic thread. A refusal drops the open record, so the book
 * and the log stay where they were.
 */
public final class ReplicationStage implements IngressHandler {
    private final Journal journal;
    private final Replicator replicator;

    public ReplicationStage(Journal journal, Replicator replicator) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.replicator = Objects.requireNonNull(replicator, "replicator");
    }

    @Override
    public void onEvent(IngressEvent event, long sequence) {
        if (event.kind() != IngressEvent.Kind.ENTER && event.kind() != IngressEvent.Kind.CANCEL) {
            return;
        }
        JournalRecord open = journal.openRecord();
        if (open == null) {
            throw new IllegalStateException("journal did not record the command");
        }
        try {
            replicator.replicate(open);
        } catch (RuntimeException ex) {
            journal.abandon();
            replicator.noteAbandoned();
            throw ex;
        }
    }
}
