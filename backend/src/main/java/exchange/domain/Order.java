package exchange.domain;

/**
 * Immutable snapshot of an order. Fills, cancels, and rejects return a new value.
 * The matching engine is the only writer, and it publishes these snapshots.
 */
public record Order(
        long id,
        String clientOrderId,
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        Long priceTicks,
        long quantity,
        long executedQuantity,
        OrderStatus status,
        RejectReason rejectReason,
        long sequence,
        String accountId,
        SelfTradeMode prevention,
        long preventedQuantity
) {
    public Order {
        if (id <= 0) {
            throw new IllegalArgumentException("id must be positive");
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (side == null || type == null || timeInForce == null || status == null) {
            throw new IllegalArgumentException("side, type, time in force, and status are required");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        if (executedQuantity < 0 || executedQuantity > quantity) {
            throw new IllegalArgumentException("executed quantity is out of range");
        }
        if (preventedQuantity < 0) {
            throw new IllegalArgumentException("prevented quantity must not be negative");
        }
        long open;
        try {
            open = Math.subtractExact(quantity, Math.addExact(executedQuantity, preventedQuantity));
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("prevented quantity is out of range");
        }
        if (open < 0) {
            throw new IllegalArgumentException("prevented quantity is out of range");
        }
        if (sequence <= 0) {
            throw new IllegalArgumentException("sequence must be positive");
        }
        prevention = SelfTradeMode.canonical(prevention);
        if (status == OrderStatus.REJECTED && rejectReason == null) {
            throw new IllegalArgumentException("a rejected order needs a reason");
        }
        if (status != OrderStatus.REJECTED && rejectReason != null) {
            throw new IllegalArgumentException("only a rejected order carries a reject reason");
        }
        switch (status) {
            case NEW -> {
                if (executedQuantity != 0 || open == 0) {
                    throw new IllegalArgumentException("a new order has no fills and still has open quantity");
                }
            }
            case PARTIALLY_FILLED -> {
                if (executedQuantity <= 0 || open == 0) {
                    throw new IllegalArgumentException("a partial fill is strictly between zero and the open quantity");
                }
            }
            case FILLED -> {
                if (open != 0 || executedQuantity <= 0) {
                    throw new IllegalArgumentException("a filled order has no open quantity");
                }
            }
            case CANCELLED, EXPIRED -> {
                if (executedQuantity >= quantity) {
                    throw new IllegalArgumentException("cancel and expire apply to quantity that is still open");
                }
            }
            case REJECTED -> {
                if (executedQuantity != 0 || preventedQuantity != 0) {
                    throw new IllegalArgumentException("a rejected order has no fills");
                }
            }
        }
        if (clientOrderId != null && clientOrderId.isBlank()) {
            clientOrderId = null;
        }
        symbol = symbol.trim();
        accountId = AccountIds.canonical(accountId);
        if (accountId == null) {
            throw new IllegalArgumentException("account id is required");
        }
    }

    public Order(
            long id,
            String clientOrderId,
            String symbol,
            Side side,
            OrderType type,
            TimeInForce timeInForce,
            Long priceTicks,
            long quantity,
            long executedQuantity,
            OrderStatus status,
            RejectReason rejectReason,
            long sequence
    ) {
        this(
                id,
                clientOrderId,
                symbol,
                side,
                type,
                timeInForce,
                priceTicks,
                quantity,
                executedQuantity,
                status,
                rejectReason,
                sequence,
                AccountIds.DESK,
                SelfTradeMode.ALLOW,
                0
        );
    }

    public Order(
            long id,
            String clientOrderId,
            String symbol,
            Side side,
            OrderType type,
            TimeInForce timeInForce,
            Long priceTicks,
            long quantity,
            long executedQuantity,
            OrderStatus status,
            RejectReason rejectReason,
            long sequence,
            String accountId
    ) {
        this(
                id,
                clientOrderId,
                symbol,
                side,
                type,
                timeInForce,
                priceTicks,
                quantity,
                executedQuantity,
                status,
                rejectReason,
                sequence,
                accountId,
                SelfTradeMode.ALLOW,
                0
        );
    }

    public long leavesQuantity() {
        return quantity - executedQuantity - preventedQuantity;
    }

    public boolean isWorking() {
        return status == OrderStatus.NEW || status == OrderStatus.PARTIALLY_FILLED;
    }

    public Order fill(long fillQuantity) {
        if (!isWorking()) {
            throw new IllegalStateException("order is not working");
        }
        if (fillQuantity <= 0 || fillQuantity > leavesQuantity()) {
            throw new IllegalArgumentException("fill quantity must be within the open quantity");
        }
        long executed = executedQuantity + fillQuantity;
        long open = quantity - executed - preventedQuantity;
        OrderStatus next = open == 0 ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
        return copy(executed, preventedQuantity, next, null);
    }

    public Order cancelRemaining() {
        if (!isWorking()) {
            throw new IllegalStateException("order is not working");
        }
        return copy(executedQuantity, preventedQuantity, OrderStatus.CANCELLED, null);
    }

    public Order expireRemaining() {
        if (!isWorking()) {
            throw new IllegalStateException("order is not working");
        }
        return copy(executedQuantity, preventedQuantity, OrderStatus.EXPIRED, null);
    }

    /**
     * Removes open quantity without a fill. The order stays working while any
     * quantity remains, and it is cancelled when the last open quantity is removed.
     */
    public Order prevent(long quantityRemoved) {
        if (!isWorking()) {
            throw new IllegalStateException("order is not working");
        }
        if (quantityRemoved <= 0 || quantityRemoved > leavesQuantity()) {
            throw new IllegalArgumentException("prevented quantity must be within the open quantity");
        }
        long prevented = preventedQuantity + quantityRemoved;
        long open = quantity - executedQuantity - prevented;
        OrderStatus next;
        if (open == 0) {
            next = OrderStatus.CANCELLED;
        } else if (executedQuantity == 0) {
            next = OrderStatus.NEW;
        } else {
            next = OrderStatus.PARTIALLY_FILLED;
        }
        return copy(executedQuantity, prevented, next, null);
    }

    public Order reject(RejectReason reason) {
        if (reason == null) {
            throw new IllegalArgumentException("reason is required");
        }
        if (executedQuantity != 0) {
            throw new IllegalStateException("a filled quantity cannot be rejected");
        }
        return copy(0, 0, OrderStatus.REJECTED, reason);
    }

    private Order copy(long executed, long prevented, OrderStatus nextStatus, RejectReason reason) {
        return new Order(
                id,
                clientOrderId,
                symbol,
                side,
                type,
                timeInForce,
                priceTicks,
                quantity,
                executed,
                nextStatus,
                reason,
                sequence,
                accountId,
                prevention,
                prevented
        );
    }
}
