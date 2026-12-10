package exchange.replicate;

import java.util.Objects;

/**
 * The ack the business-logic thread waits on. One command is in flight, so a single decision
 * cell is enough: the waiter returns when that cell names its index, or when the replicator closes.
 */
public final class ReplicaVerdict {
    public record Decision(
            long ticket,
            long index,
            boolean accepted,
            ReplicaReject reason,
            String detail,
            int chain
    ) {
        static Decision closed(long ticket) {
            return new Decision(ticket, 0L, false, ReplicaReject.CLOSED, "replicator is closed", 0);
        }
    }

    private final Object mutex = new Object();
    private Decision latest = new Decision(-1L, 0L, false, null, null, 0);
    private boolean closed;

    public void accept(long ticket, ReplicaFrame frame) {
        if (ticket < 0) {
            throw new IllegalArgumentException("ticket must be non-negative");
        }
        Objects.requireNonNull(frame, "frame");
        publish(new Decision(ticket, frame.index(), true, null, null, frame.chain()));
    }

    public void reject(long ticket, long index, ReplicaReject reason, String detail) {
        if (ticket < 0) {
            throw new IllegalArgumentException("ticket must be non-negative");
        }
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        publish(new Decision(ticket, index, false, Objects.requireNonNull(reason, "reason"), detail, 0));
    }

    public Decision await(long ticket) throws InterruptedException {
        if (ticket < 0) {
            throw new IllegalArgumentException("ticket must be non-negative");
        }
        synchronized (mutex) {
            while (latest.ticket() != ticket && !closed) {
                mutex.wait();
            }
            if (latest.ticket() == ticket) {
                return latest;
            }
            return Decision.closed(ticket);
        }
    }

    public void close() {
        synchronized (mutex) {
            closed = true;
            mutex.notifyAll();
        }
    }

    private void publish(Decision decision) {
        synchronized (mutex) {
            latest = decision;
            mutex.notifyAll();
        }
    }
}
