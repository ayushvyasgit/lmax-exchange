package exchange.ingress;

import exchange.engine.MatchingEngine;

/**
 * The only ingress stage that calls the matching engine. It runs last, on the consumer thread.
 * An enter or a cancel applies the command the unmarshall stage installed from the confirmed
 * line. The object the producer wrote is not submitted.
 */
public final class MatchingHandler {
    public void apply(MatchingEngine engine, IngressEvent event) {
        switch (event.kind()) {
            case ENTER -> {
                if (!event.unmarshalled() || event.decodedOrder() == null) {
                    throw new IllegalStateException("enter was not unmarshalled");
                }
                event.storeMatch(engine.submit(event.decodedOrder()));
            }
            case CANCEL -> {
                if (!event.unmarshalled() || event.decodedCancelId() <= 0) {
                    throw new IllegalStateException("cancel was not unmarshalled");
                }
                event.storeMatch(engine.cancel(event.decodedCancelId()));
            }
            case APPLY -> event.storeValue(event.action().apply(engine));
            case NONE, SKIP -> event.storeValue(null);
        }
    }
}
