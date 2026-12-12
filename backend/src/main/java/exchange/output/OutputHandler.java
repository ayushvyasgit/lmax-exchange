package exchange.output;

/**
 * Encodes one published slot. Called on the output processor, never on the
 * business-logic thread. The return value is how many messages were handed
 * onward. The handler must not call back into the gateway or the engine.
 */
@FunctionalInterface
public interface OutputHandler {
    OutputHandler NONE = event -> 0;

    int onEvent(OutputEvent event);
}
