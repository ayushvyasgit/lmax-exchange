package exchange.unmarshal;

import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.journal.Journal;
import exchange.journal.JournalKind;
import exchange.journal.JournalRecord;
import exchange.replicate.Replicator;

import java.util.Objects;

/**
 * Decodes the journal line the replica has just confirmed and installs that command on the
 * slot. The match then applies the decoded command. When the line and the object on the ring
 * disagree, the open record is dropped and the replica forgets the line, so the book does
 * not change and a replay does not apply it either. Runs on the business-logic thread.
 */
public final class UnmarshallStage implements IngressHandler {
    private final Journal journal;
    private final Replicator replicator;
    private final UnmarshalTracker tracker;

    public UnmarshallStage(Journal journal, Replicator replicator, UnmarshalTracker tracker) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.replicator = Objects.requireNonNull(replicator, "replicator");
        this.tracker = Objects.requireNonNull(tracker, "tracker");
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
            DecodedCommand decoded = Unmarshaller.decode(open.index(), open.line());
            Unmarshaller.requireAgrees(event, decoded);
            install(event, decoded);
            tracker.accepted(decoded);
        } catch (UnmarshalException ex) {
            rewind(open, ex);
        } catch (RuntimeException ex) {
            String message = ex.getMessage();
            UnmarshalException wrapped = new UnmarshalException(
                    UnmarshalReject.LINE,
                    open.index(),
                    message == null || message.isBlank() ? "line is not a command" : "line is not a command: " + message
            );
            wrapped.addSuppressed(ex);
            rewind(open, wrapped);
        }
    }

    private static void install(IngressEvent event, DecodedCommand decoded) {
        if (decoded.kind() == JournalKind.ENTER) {
            event.installEnter(decoded.order());
        } else {
            event.installCancel(decoded.cancelOrderId());
        }
    }

    private void rewind(JournalRecord open, UnmarshalException error) {
        try {
            replicator.release(open.index());
        } catch (RuntimeException releaseError) {
            error.addSuppressed(releaseError);
        }
        journal.abandon();
        tracker.rejected(error);
        throw error;
    }
}
