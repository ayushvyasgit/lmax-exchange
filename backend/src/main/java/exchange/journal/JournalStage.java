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

    public JournalStage(Journal journal) {
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    @Override
    public void onEvent(IngressEvent event, long sequence) {
        journal.append(event, sequence);
    }

    @Override
    public void afterEvent(IngressEvent event, long sequence) {
        journal.sealIfOpen(event);
    }
}
