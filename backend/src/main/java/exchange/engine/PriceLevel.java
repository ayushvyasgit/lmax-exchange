package exchange.engine;

import exchange.domain.Order;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.function.Consumer;

/** FIFO queue of resting orders at one price. The head is the next order to be filled. */
final class PriceLevel {
    private final long priceTicks;
    private final ArrayDeque<Order> orders = new ArrayDeque<>();
    private long totalQuantity;

    PriceLevel(long priceTicks) {
        this.priceTicks = priceTicks;
    }

    long priceTicks() {
        return priceTicks;
    }

    long totalQuantity() {
        return totalQuantity;
    }

    int orderCount() {
        return orders.size();
    }

    void forEach(Consumer<Order> action) {
        for (Order order : orders) {
            action.accept(order);
        }
    }

    Order peek() {
        return orders.peekFirst();
    }

    void add(Order order) {
        if (order.priceTicks() == null || order.priceTicks() != priceTicks) {
            throw new IllegalArgumentException("order price does not match the level");
        }
        if (!order.isWorking()) {
            throw new IllegalArgumentException("only a working order can join a level");
        }
        orders.addLast(order);
        totalQuantity = Math.addExact(totalQuantity, order.leavesQuantity());
    }

    void replaceHead(Order previous, Order updated) {
        Order head = orders.pollFirst();
        if (head == null || head.id() != previous.id()) {
            throw new IllegalStateException("price level head changed");
        }
        totalQuantity -= previous.leavesQuantity();
        if (updated.leavesQuantity() > 0) {
            orders.addFirst(updated);
            totalQuantity = Math.addExact(totalQuantity, updated.leavesQuantity());
        }
        if (totalQuantity < 0) {
            throw new IllegalStateException("price level quantity went negative");
        }
    }

    boolean remove(long orderId) {
        Iterator<Order> iterator = orders.iterator();
        while (iterator.hasNext()) {
            Order order = iterator.next();
            if (order.id() == orderId) {
                totalQuantity -= order.leavesQuantity();
                iterator.remove();
                return true;
            }
        }
        return false;
    }
}
