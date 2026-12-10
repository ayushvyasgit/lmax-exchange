package exchange.replicate;

/**
 * Runs on the replica thread before a frame is confirmed. It can wait, or refuse the frame
 * by throwing {@link ReplicaRejectException}. It must not call back into the gateway.
 */
@FunctionalInterface
public interface ReplicaPause {
    void onFrame(ReplicaFrame frame) throws InterruptedException;
}
