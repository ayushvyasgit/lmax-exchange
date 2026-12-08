package exchange.ingress;

/**
 * A stage in front of the match. It runs on the business-logic thread and must not call the
 * engine or the gateway. The matching handler is the only stage that applies a command to the book.
 * A later journal writes its record from here, before the book changes.
 */
@FunctionalInterface
public interface IngressHandler {
    void onEvent(IngressEvent event, long sequence);
}
