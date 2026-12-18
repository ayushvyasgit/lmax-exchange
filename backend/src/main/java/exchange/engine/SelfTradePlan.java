package exchange.engine;

import exchange.domain.Order;
import exchange.domain.SelfTradeMode;

import java.util.ArrayList;
import java.util.List;

/**
 * The fills and the preventions an aggressor will apply, in price-time order.
 * The plan does not touch the book. A fill-or-kill order is fillable only when
 * {@link #filled()} covers its quantity, so a rejection leaves the book unchanged.
 * {@link SelfTradeMode#ALLOW} trades with the same account. Every other mode
 * removes that overlap without a print.
 */
public final class SelfTradePlan {
    public static final String RESTING_CANCELLED = "self-trade prevented: resting order cancelled";
    public static final String AGGRESSOR_CANCELLED = "self-trade prevented: aggressor cancelled";
    public static final String DECREMENTED = "self-trade prevented: quantity decremented";

    public enum Action {
        TRADE,
        CANCEL_RESTING,
        DECREMENT,
        STOP
    }

    /**
     * One step. {@code quantity} is the fill, the resting quantity cancelled,
     * the overlap removed from both sides, or the aggressor quantity stopped.
     */
    public record Step(Action action, long restingOrderId, long quantity) {
        public Step {
            if (action == null) {
                throw new IllegalArgumentException("action is required");
            }
            if (restingOrderId <= 0) {
                throw new IllegalArgumentException("resting order id must be positive");
            }
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
        }
    }

    private final List<Step> steps;
    private final long filled;
    private final boolean aggressorStopped;

    private SelfTradePlan(List<Step> steps, long filled, boolean aggressorStopped) {
        this.steps = steps;
        this.filled = filled;
        this.aggressorStopped = aggressorStopped;
    }

    public static SelfTradePlan plan(List<Order> crossing, Order aggressor) {
        if (crossing == null) {
            throw new IllegalArgumentException("crossing orders are required");
        }
        if (aggressor == null) {
            throw new IllegalArgumentException("aggressor is required");
        }
        if (aggressor.accountId() == null) {
            throw new IllegalArgumentException("aggressor account is required");
        }
        SelfTradeMode mode = aggressor.prevention();
        long leaves = aggressor.leavesQuantity();
        long filled = 0;
        boolean stopped = false;
        List<Step> steps = new ArrayList<>();
        for (Order resting : crossing) {
            if (leaves == 0 || stopped) {
                break;
            }
            if (resting == null || resting.accountId() == null) {
                throw new IllegalArgumentException("resting order is required");
            }
            long available = resting.leavesQuantity();
            if (available <= 0) {
                throw new IllegalArgumentException("resting order " + resting.id() + " is not open");
            }
            if (!sameAccount(aggressor, resting) || mode == SelfTradeMode.ALLOW) {
                long quantity = Math.min(leaves, available);
                steps.add(new Step(Action.TRADE, resting.id(), quantity));
                leaves -= quantity;
                filled += quantity;
                continue;
            }
            switch (mode) {
                case CANCEL_RESTING -> steps.add(new Step(Action.CANCEL_RESTING, resting.id(), available));
                case CANCEL_AGGRESSOR -> {
                    steps.add(new Step(Action.STOP, resting.id(), leaves));
                    stopped = true;
                }
                case CANCEL_BOTH -> {
                    steps.add(new Step(Action.CANCEL_RESTING, resting.id(), available));
                    steps.add(new Step(Action.STOP, resting.id(), leaves));
                    stopped = true;
                }
                case DECREMENT -> {
                    long quantity = Math.min(leaves, available);
                    steps.add(new Step(Action.DECREMENT, resting.id(), quantity));
                    leaves -= quantity;
                }
                case ALLOW -> throw new IllegalStateException("allow is traded above");
            }
        }
        return new SelfTradePlan(List.copyOf(steps), filled, stopped);
    }

    public List<Step> steps() {
        return steps;
    }

    /** Quantity that prints. Prevented quantity is not included. */
    public long filled() {
        return filled;
    }

    public boolean aggressorStopped() {
        return aggressorStopped;
    }

    public static boolean sameAccount(Order left, Order right) {
        return left.accountId().equals(right.accountId());
    }
}
