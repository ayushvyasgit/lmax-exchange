package exchange.journal;

import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.ingress.IngressObserver;

import java.util.Objects;

/**
 * Journals a command before the match and seals it afterwards. Both calls run on the
 * business-logic thread. The stage does not touch the engine.
 */
public final class JournalStage implements IngressHandler, IngressObserver {
    private final Journal journal;
    private final JournalSink sink;

    public JournalStage(Journal journal) {
        this(journal, null);
    }

    public JournalStage(Journal journal, JournalSink sink) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.sink = sink;
    }

    @Override
    public void onEvent(IngressEvent event, long sequence) {
        if (sink != null && sink.faulted()) {
            throw new IllegalStateException("durable journal is closed");
        }
        journal.append(event, sequence);
    }

    @Override
    public void afterEvent(IngressEvent event, long sequence) {
        JournalRecord sealed = journal.sealIfOpen(event);
        if (sealed == null || sink == null) {
            return;
        }
        try {
            sink.append(sealed);
        } catch (RuntimeException ex) {
            sink.noteFault(ex);
            event.storeFailure(ex);
        }
    }
}
