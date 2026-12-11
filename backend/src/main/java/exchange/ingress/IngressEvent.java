package exchange.ingress;

import exchange.domain.NewOrder;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;

import java.util.Objects;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * One preallocated slot on the input ring. The publisher writes the command, publishes the
 * sequence, then waits until {@link #markReady()} stores the result in this same object.
 * The result is copied out before {@link #markTaken()}, which is what lets the consumer reuse the slot.
 */
public final class IngressEvent {
    public enum Kind {
        NONE,
        ENTER,
        CANCEL,
        APPLY,
        SKIP
    }

    private static final int SPIN_TRIES = 2_000;
    private static final long PARK_NANOS = 2_000L;
    private static final long UNSET = Long.MIN_VALUE;

    private Kind kind = Kind.NONE;
    private long sequence = UNSET;
    private NewOrder order;
    private long orderId;
    private boolean unmarshalled;
    private NewOrder decodedOrder;
    private long decodedCancelId;
    private Function<MatchingEngine, ?> action;
    private MatchResult match;
    private Object value;
    private RuntimeException failure;
    private volatile long readySequence = UNSET;
    private volatile long takenSequence = UNSET;

    public void prepare(long sequence) {
        this.sequence = sequence;
        this.kind = Kind.NONE;
        this.order = null;
        this.orderId = 0L;
        this.unmarshalled = false;
        this.decodedOrder = null;
        this.decodedCancelId = 0L;
        this.action = null;
        this.match = null;
        this.value = null;
        this.failure = null;
        this.readySequence = UNSET;
        this.takenSequence = UNSET;
    }

    public void enter(NewOrder order) {
        this.kind = Kind.ENTER;
        this.order = Objects.requireNonNull(order, "order");
    }

    public void cancel(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        this.kind = Kind.CANCEL;
        this.orderId = orderId;
    }

    public void apply(Function<MatchingEngine, ?> action) {
        this.kind = Kind.APPLY;
        this.action = Objects.requireNonNull(action, "action");
    }

    /** The publisher failed before the command was armed. The consumer must not wait for a take. */
    public void skip() {
        this.kind = Kind.SKIP;
        this.order = null;
        this.action = null;
    }

    public Kind kind() {
        return kind;
    }

    public long sequence() {
        return sequence;
    }

    public NewOrder order() {
        return order;
    }

    public long orderId() {
        return orderId;
    }

    /** The command decoded from the confirmed journal line. The book applies this, not {@link #order()}. */
    public void installEnter(NewOrder order) {
        this.unmarshalled = true;
        this.decodedOrder = Objects.requireNonNull(order, "order");
        this.decodedCancelId = 0L;
    }

    /** The cancel id decoded from the confirmed journal line. */
    public void installCancel(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("order id must be positive");
        }
        this.unmarshalled = true;
        this.decodedOrder = null;
        this.decodedCancelId = orderId;
    }

    public boolean unmarshalled() {
        return unmarshalled;
    }

    public NewOrder decodedOrder() {
        return decodedOrder;
    }

    public long decodedCancelId() {
        return decodedCancelId;
    }

    public Function<MatchingEngine, ?> action() {
        return action;
    }

    public void storeMatch(MatchResult result) {
        this.match = Objects.requireNonNull(result, "result");
    }

    public void storeValue(Object value) {
        this.value = value;
    }

    public void storeFailure(RuntimeException failure) {
        this.failure = Objects.requireNonNull(failure, "failure");
    }

    public MatchResult matchResult() {
        return match;
    }

    public Object value() {
        return value;
    }

    public RuntimeException failure() {
        return failure;
    }

    public void markReady() {
        readySequence = sequence;
    }

    public void markTaken() {
        takenSequence = sequence;
    }

    public void awaitReady(BooleanSupplier abort) throws InterruptedException {
        Objects.requireNonNull(abort, "abort");
        int spins = 0;
        while (readySequence != sequence) {
            if (spins < SPIN_TRIES) {
                Thread.onSpinWait();
                spins++;
                continue;
            }
            if (Thread.interrupted()) {
                throw new InterruptedException("interrupted while waiting for the business logic processor");
            }
            if (abort.getAsBoolean()) {
                throw new IllegalStateException("business logic processor stopped before the command completed");
            }
            LockSupport.parkNanos(PARK_NANOS);
        }
    }

    public void awaitTaken(BooleanSupplier abort) {
        Objects.requireNonNull(abort, "abort");
        int spins = 0;
        while (takenSequence != sequence) {
            if (abort.getAsBoolean() || Thread.interrupted()) {
                return;
            }
            if (spins < SPIN_TRIES) {
                Thread.onSpinWait();
                spins++;
                continue;
            }
            LockSupport.parkNanos(PARK_NANOS);
        }
    }
}
