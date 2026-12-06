package exchange.engine;

import exchange.domain.DepthSnapshot;
import exchange.domain.ExecType;
import exchange.domain.ExecutionReport;
import exchange.domain.Instrument;
import exchange.domain.InstrumentRegistry;
import exchange.domain.NewOrder;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.OrderValidator;
import exchange.domain.RejectReason;
import exchange.domain.TimeInForce;
import exchange.domain.Trade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Single-threaded price-time matcher. Call it from one thread only; {@link EngineGateway}
 * is the ingress that enforces that. Ids and sequences come from counters, not from the clock,
 * so two engines fed the same commands produce the same trades.
 */
public final class MatchingEngine {
    private final InstrumentRegistry instruments;
    private final Map<String, OrderBook> books = new HashMap<>();
    private final Map<Long, Order> orders = new HashMap<>();
    private final Map<String, Long> clientOrderIds = new HashMap<>();
    private long nextOrderId = 1;
    private long nextTradeId = 1;
    private long nextSequence = 1;

    public MatchingEngine(InstrumentRegistry instruments) {
        this.instruments = instruments;
    }

    public static MatchingEngine withDefaults() {
        return new MatchingEngine(InstrumentRegistry.defaults());
    }

    public List<Instrument> instruments() {
        return instruments.all();
    }

    public Instrument requireInstrument(String symbol) {
        return instruments.find(symbol).orElseThrow(() -> new MatchingException(
                MatchingException.Code.UNKNOWN_INSTRUMENT,
                "unknown symbol " + symbol));
    }

    public MatchResult submit(NewOrder command) {
        if (command.symbol() == null || command.symbol().isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (command.side() == null || command.type() == null || command.timeInForce() == null) {
            throw new IllegalArgumentException("side, type, and time in force are required");
        }
        if (command.quantity() <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }

        Instrument instrument = requireInstrument(command.symbol());
        String clientOrderId = usableClientOrderId(command.clientOrderId());
        Optional<RejectReason> invalid = OrderValidator.validate(command, instrument);
        if (clientOrderId != null && clientOrderIds.containsKey(clientKey(instrument.symbol(), clientOrderId))) {
            throw new MatchingException(
                    MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID,
                    "client order id " + clientOrderId + " is already in use for " + instrument.symbol());
        }

        long id = nextOrderId++;
        long sequence = nextSequence++;
        Order incoming = new Order(
                id,
                clientOrderId,
                instrument.symbol(),
                command.side(),
                command.type(),
                command.timeInForce(),
                command.priceTicks(),
                command.quantity(),
                0,
                OrderStatus.NEW,
                null,
                sequence
        );
        if (invalid.isPresent()) {
            return storeReject(instrument, incoming.reject(invalid.get()));
        }

        OrderBook book = book(instrument);
        if (command.timeInForce() == TimeInForce.FOK && book.crossingQuantity(incoming) < incoming.quantity()) {
            return storeReject(instrument, incoming.reject(RejectReason.FOK_NOT_FILLABLE));
        }
        boolean takesLiquidityNow = command.type() == OrderType.MARKET || command.timeInForce() == TimeInForce.IOC;
        if (takesLiquidityNow && book.crossingQuantity(incoming) == 0) {
            return storeReject(instrument, incoming.reject(RejectReason.NO_LIQUIDITY));
        }

        List<Trade> trades = new ArrayList<>();
        List<ExecutionReport> reports = new ArrayList<>();
        orders.put(incoming.id(), incoming);
        rememberClient(incoming);
        book.noteSequence(sequence);
        reports.add(ExecutionReport.of(incoming, ExecType.NEW, 0, null, null, null, sequence));

        Order aggressor = incoming;
        while (aggressor.leavesQuantity() > 0) {
            OrderBook.Take take = book.take(aggressor);
            if (take == null) {
                break;
            }
            long tradeId = nextTradeId++;
            long tradeSequence = nextSequence++;
            Trade trade = new Trade(
                    tradeId,
                    instrument.symbol(),
                    take.priceTicks(),
                    take.quantity(),
                    aggressor.id(),
                    take.resting().id(),
                    aggressor.side(),
                    tradeSequence
            );
            aggressor = aggressor.fill(take.quantity());
            orders.put(aggressor.id(), aggressor);
            orders.put(take.resting().id(), take.resting());
            book.recordTrade(trade);
            book.noteSequence(tradeSequence);
            trades.add(trade);
            reports.add(ExecutionReport.of(
                    aggressor, ExecType.TRADE, take.quantity(), take.priceTicks(), tradeId, null, tradeSequence));
            reports.add(ExecutionReport.of(
                    take.resting(), ExecType.TRADE, take.quantity(), take.priceTicks(), tradeId, null, tradeSequence));
        }

        if (aggressor.timeInForce() == TimeInForce.FOK && aggressor.leavesQuantity() > 0) {
            throw new IllegalStateException("fill-or-kill order was accepted without a full fill");
        }
        if (aggressor.leavesQuantity() > 0) {
            if (rests(aggressor)) {
                book.rest(aggressor);
            } else {
                long expireSequence = nextSequence++;
                aggressor = aggressor.expireRemaining();
                orders.put(aggressor.id(), aggressor);
                book.noteSequence(expireSequence);
                reports.add(ExecutionReport.of(
                        aggressor, ExecType.EXPIRED, 0, null, null, "remainder expired", expireSequence));
            }
        }
        return new MatchResult(aggressor, trades, reports);
    }

    public MatchResult cancel(long orderId) {
        Order order = orders.get(orderId);
        if (order == null) {
            throw new MatchingException(
                    MatchingException.Code.UNKNOWN_ORDER,
                    "order " + orderId + " does not exist");
        }
        if (!order.isWorking()) {
            throw new MatchingException(
                    MatchingException.Code.ORDER_NOT_WORKING,
                    "order " + orderId + " is " + order.status());
        }
        OrderBook book = books.get(order.symbol());
        if (book == null || !book.cancel(order)) {
            throw new IllegalStateException("working order " + orderId + " is missing from the book");
        }
        Order cancelled = order.cancelRemaining();
        orders.put(orderId, cancelled);
        long sequence = nextSequence++;
        book.noteSequence(sequence);
        return new MatchResult(
                cancelled,
                List.of(),
                List.of(ExecutionReport.of(cancelled, ExecType.CANCELLED, 0, null, null, "cancelled", sequence))
        );
    }

    public Optional<Order> find(long orderId) {
        return Optional.ofNullable(orders.get(orderId));
    }

    public List<Order> orders(String symbol, boolean workingOnly) {
        String canonical = requireInstrument(symbol).symbol();
        return orders.values().stream()
                .filter(order -> order.symbol().equals(canonical))
                .filter(order -> !workingOnly || order.isWorking())
                .sorted(Comparator.comparingLong(Order::id))
                .toList();
    }

    public DepthSnapshot depth(String symbol, int levels) {
        if (levels <= 0) {
            throw new IllegalArgumentException("depth must be positive");
        }
        Instrument instrument = requireInstrument(symbol);
        OrderBook book = books.get(instrument.symbol());
        if (book == null) {
            return new DepthSnapshot(instrument.symbol(), 0, List.of(), List.of());
        }
        return book.depth(levels);
    }

    public List<Trade> trades(String symbol, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        Instrument instrument = requireInstrument(symbol);
        OrderBook book = books.get(instrument.symbol());
        if (book == null) {
            return List.of();
        }
        return book.recentTrades(limit);
    }

    private MatchResult storeReject(Instrument instrument, Order rejected) {
        orders.put(rejected.id(), rejected);
        rememberClient(rejected);
        book(instrument).noteSequence(rejected.sequence());
        return new MatchResult(
                rejected,
                List.of(),
                List.of(ExecutionReport.of(
                        rejected,
                        ExecType.REJECTED,
                        0,
                        null,
                        null,
                        rejected.rejectReason().message(),
                        rejected.sequence()))
        );
    }

    private void rememberClient(Order order) {
        if (order.clientOrderId() != null) {
            clientOrderIds.put(clientKey(order.symbol(), order.clientOrderId()), order.id());
        }
    }

    private OrderBook book(Instrument instrument) {
        return books.computeIfAbsent(instrument.symbol(), ignored -> new OrderBook(instrument));
    }

    private static boolean rests(Order order) {
        return order.type() == OrderType.LIMIT && order.timeInForce() == TimeInForce.GTC;
    }

    private static String usableClientOrderId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return OrderValidator.isValidClientOrderId(trimmed) ? trimmed : null;
    }

    private static String clientKey(String symbol, String clientOrderId) {
        return symbol + '\0' + clientOrderId;
    }
}
