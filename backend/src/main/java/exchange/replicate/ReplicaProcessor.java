package exchange.replicate;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The second consumer. It recomputes each frame's checksum on its own thread and publishes
 * an ack. The business-logic thread does not treat the line as durable until that ack lands.
 */
public final class ReplicaProcessor implements Runnable {
    private final ReplicaRing ring;
    private final ReplicaLog log;
    private final ReplicaVerdict verdict;
    private final ReplicaPause pause;
    private final AtomicBoolean running = new AtomicBoolean();
    private final Thread thread;

    public ReplicaProcessor(ReplicaRing ring, ReplicaLog log, ReplicaVerdict verdict, ReplicaPause pause) {
        this.ring = Objects.requireNonNull(ring, "ring");
        this.log = Objects.requireNonNull(log, "log");
        this.verdict = Objects.requireNonNull(verdict, "verdict");
        this.pause = Objects.requireNonNull(pause, "pause");
        this.thread = new Thread(this, "replica-processor");
        this.thread.setDaemon(true);
    }

    public void start() {
        running.set(true);
        thread.start();
    }

    public void interrupt() {
        thread.interrupt();
    }

    public boolean running() {
        return running.get();
    }

    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        thread.join(unit.toMillis(timeout));
        return !thread.isAlive();
    }

    @Override
    public void run() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                ReplicaRing.Delivery delivery = ring.take();
                if (delivery == null || !decide(delivery)) {
                    return;
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            running.set(false);
            verdict.close();
        }
    }

    private boolean decide(ReplicaRing.Delivery delivery) {
        ReplicaFrame frame = delivery.frame();
        long ticket = delivery.sequence();
        if (frame.release()) {
            return release(ticket, frame);
        }
        try {
            pause.onFrame(frame);
        } catch (ReplicaRejectException ex) {
            log.refuse(frame, ex);
            verdict.reject(ticket, frame.index(), ex.reason(), ex.getMessage());
            return true;
        } catch (InterruptedException ex) {
            return stop(ticket, frame);
        } catch (RuntimeException ex) {
            return fault(ticket, frame, ex);
        }
        try {
            log.confirm(frame);
        } catch (ReplicaRejectException ex) {
            verdict.reject(ticket, frame.index(), ex.reason(), ex.getMessage());
            return true;
        } catch (RuntimeException ex) {
            return fault(ticket, frame, ex);
        }
        verdict.accept(ticket, frame);
        return true;
    }

    private boolean release(long ticket, ReplicaFrame frame) {
        try {
            log.release(frame.index());
        } catch (RuntimeException ex) {
            return fault(ticket, frame, ex);
        }
        verdict.accept(ticket, frame);
        return true;
    }

    private boolean stop(long ticket, ReplicaFrame frame) {
        ReplicaRejectException closed = new ReplicaRejectException(ReplicaReject.CLOSED, "replica interrupted");
        log.refuse(frame, closed);
        verdict.reject(ticket, frame.index(), ReplicaReject.CLOSED, closed.getMessage());
        Thread.currentThread().interrupt();
        return false;
    }

    private boolean fault(long ticket, ReplicaFrame frame, RuntimeException ex) {
        String detail = ex.getMessage() == null || ex.getMessage().isBlank()
                ? ex.getClass().getSimpleName()
                : ex.getMessage();
        log.refuse(frame, new ReplicaRejectException(ReplicaReject.FAULT, detail));
        verdict.reject(ticket, frame.index(), ReplicaReject.FAULT, detail);
        return true;
    }
}
