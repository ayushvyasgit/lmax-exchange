package exchange.ingress;

/**
 * Sees a command after the matching handler, still on the business-logic thread, and still
 * before the slot is marked ready. It must not call the gateway. A journal seals its record here.
 */
public interface IngressObserver {
    void afterEvent(IngressEvent event, long sequence);
}
