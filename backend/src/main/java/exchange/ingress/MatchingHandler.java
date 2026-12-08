package exchange.ingress;

import exchange.engine.MatchingEngine;

/** The only ingress stage that calls the matching engine. It runs last, on the consumer thread. */
public final class MatchingHandler {
    public void apply(MatchingEngine engine, IngressEvent event) {
        switch (event.kind()) {
            case ENTER -> event.storeMatch(engine.submit(event.order()));
            case CANCEL -> event.storeMatch(engine.cancel(event.orderId()));
            case APPLY -> event.storeValue(event.action().apply(engine));
            case NONE, SKIP -> event.storeValue(null);
        }
    }
}
