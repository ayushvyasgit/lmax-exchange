package exchange.domain;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Applies fills to account positions. The book is deterministic: the same fills
 * in the same order produce the same costs, averages, and realized pnl.
 * Integer division truncates toward zero. Closing a slice of a position removes
 * {@code openCost * closing / openQuantity} of the cost, which keeps the residual
 * on whatever quantity remains.
 */
public final class PositionBook {
    private final Map<String, Position> positions = new HashMap<>();

    public Position apply(String accountId, String symbol, Side side, long priceTicks, long quantity, long sequence) {
        String account = AccountIds.canonical(accountId);
        if (account == null) {
            throw new IllegalArgumentException("account id is required");
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        String canonicalSymbol = symbol.trim().toUpperCase();
        if (side == null) {
            throw new IllegalArgumentException("side is required");
        }
        if (priceTicks <= 0 || quantity <= 0) {
            throw new IllegalArgumentException("price and quantity must be positive");
        }
        if (sequence <= 0) {
            throw new IllegalArgumentException("sequence must be positive");
        }

        String key = key(account, canonicalSymbol);
        Position current = positions.get(key);
        if (current != null && sequence < current.sequence()) {
            throw new IllegalArgumentException("position sequence moved backwards");
        }

        long net = current == null ? 0 : current.netQuantity();
        long cost = current == null ? 0 : current.openCostTicks();
        long realized = current == null ? 0 : current.realizedPnlTicks();
        long bought = current == null ? 0 : current.buyQuantity();
        long sold = current == null ? 0 : current.sellQuantity();
        int trades = current == null ? 0 : current.tradeCount();

        long signed = side == Side.BUY ? quantity : -quantity;
        if (side == Side.BUY) {
            bought = Math.addExact(bought, quantity);
        } else {
            sold = Math.addExact(sold, quantity);
        }
        trades = Math.addExact(trades, 1);

        if (net == 0 || Long.signum(net) == Long.signum(signed)) {
            cost = Math.addExact(cost, Math.multiplyExact(priceTicks, quantity));
            net = Math.addExact(net, signed);
        } else {
            long openAbs = Math.abs(net);
            long closing = Math.min(openAbs, quantity);
            long closeCost = Math.multiplyExact(cost, closing) / openAbs;
            long closeValue = Math.multiplyExact(priceTicks, closing);
            if (net > 0) {
                realized = Math.addExact(realized, Math.subtractExact(closeValue, closeCost));
            } else {
                realized = Math.addExact(realized, Math.subtractExact(closeCost, closeValue));
            }
            cost = Math.subtractExact(cost, closeCost);
            long leftover = quantity - closing;
            if (leftover == 0) {
                net = Math.addExact(net, signed);
                if (net == 0) {
                    if (cost != 0) {
                        throw new IllegalStateException("open cost left on a flat position");
                    }
                }
            } else {
                cost = Math.multiplyExact(priceTicks, leftover);
                net = side == Side.BUY ? leftover : -leftover;
            }
        }

        long average = net == 0 ? 0 : cost / Math.abs(net);
        Position next = new Position(
                account,
                canonicalSymbol,
                net,
                cost,
                average,
                realized,
                bought,
                sold,
                trades,
                sequence
        );
        positions.put(key, next);
        return next;
    }

    public Optional<Position> find(String accountId, String symbol) {
        String account = AccountIds.canonical(accountId);
        if (account == null || symbol == null || symbol.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(positions.get(key(account, symbol.trim().toUpperCase())));
    }

    public List<Position> forAccount(String accountId) {
        String account = AccountIds.canonical(accountId);
        if (account == null) {
            throw new IllegalArgumentException("account id is required");
        }
        return positions.values().stream()
                .filter(position -> position.accountId().equals(account))
                .sorted(Comparator.comparing(Position::symbol))
                .toList();
    }

    /**
     * Loads captured positions into an empty book. The caller has already checked
     * that the averages match the open cost. Later fills continue from these values.
     */
    public void restore(List<Position> image) {
        if (image == null) {
            throw new IllegalArgumentException("positions are required");
        }
        if (!positions.isEmpty()) {
            throw new IllegalStateException("position book is not empty");
        }
        for (Position position : image) {
            String key = key(position.accountId(), position.symbol());
            Position previous = positions.putIfAbsent(key, position);
            if (previous != null) {
                throw new IllegalArgumentException(
                        "duplicate position " + position.accountId() + " " + position.symbol());
            }
        }
    }

    public List<Position> all() {
        return positions.values().stream()
                .sorted(Comparator.comparing(Position::accountId).thenComparing(Position::symbol))
                .toList();
    }

    private static String key(String accountId, String symbol) {
        return accountId + '\0' + symbol;
    }
}
