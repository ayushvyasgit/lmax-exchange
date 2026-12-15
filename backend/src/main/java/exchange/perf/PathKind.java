package exchange.perf;

/**
 * A timed path. {@link #MATCH} calls the engine on the probe thread.
 * The other four go through a private input ring. {@link #READ} is not journaled.
 * {@link #REST}, {@link #TAKE}, and {@link #CANCEL} wait for the journal, the replica,
 * and the decode, and they publish onto the output ring before the caller is released.
 * Encoding the output stays off that sample.
 */
public enum PathKind {
    MATCH,
    READ,
    REST,
    TAKE,
    CANCEL
}
