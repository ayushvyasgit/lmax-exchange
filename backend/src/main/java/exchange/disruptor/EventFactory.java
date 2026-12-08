package exchange.disruptor;

/** Builds one preallocated slot. The ring calls this once per index at construction, never on the hot path. */
@FunctionalInterface
public interface EventFactory<T> {
    T newInstance();
}
