package exchange.perf;

/** A probe is already timing a private book. The live book is not involved. */
public final class ProbeBusyException extends RuntimeException {
    public ProbeBusyException() {
        super("a probe is already running");
    }
}
