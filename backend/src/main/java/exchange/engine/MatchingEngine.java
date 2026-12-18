package exchange.engine;

import exchange.domain.Account;
import exchange.domain.AccountIds;
import exchange.domain.AccountRegistry;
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
import exchange.domain.Position;
import exchange.domain.PositionBook;
import exchange.domain.RejectReason;
import exchange.domain.TimeInForce;
import exchange.domain.Trade;
import exchange.snapshot.BookImage;
import exchange.snapshot.SymbolBook;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Single-threaded price-time matcher. Call it from one thread only. {@link EngineGateway}
 * is that thread: producers publish onto the input ring and this object runs on the consumer.
 * Ids and sequences come from counters, not from the clock, so two engines fed the same commands
 * produce the same trades and the same positions.
 */
public final class MatchingEngine {
    public static final int MARKET_DEPTH = 100;
    public static final int MAX_REPORTS = 100;

    private final InstrumentRegistry instruments;
    private final AccountRegistry accountRegistry;
    private final PositionBook positionBook = new PositionBook();
    private final Map<String, OrderBook> books = new HashMap<>();
    private final Map<Long, Order> orders = new HashMap<>();
    private final Map<String, Long> clientOrderIds = new HashMap<>();
    private final Map<String, ArrayDeque<ExecutionReport>> recentReports = new HashMap<>();
    private MarketListener marketListener = MarketListener.NONE;
    private long nextOrderId = 1;
    private long nextTradeId = 1;
    private long nextSequence = 1;

    public MatchingEngine(InstrumentRegistry instruments) {
        this(instruments, AccountRegistry.defaults());
    }

    public MatchingEngine(InstrumentRegistry instruments, AccountRegistry accounts) {
        this.instruments = instruments;
        this.accountRegistry = accounts;
    }

    public static MatchingEngine withDefaults() {
        return new MatchingEngine(InstrumentRegistry.defaults());
    }

    public void setMarketListener(MarketListener listener) {
        this.marketListener = listener == null ? MarketListener.NONE : listener;
    }

    public List<Instrument> instruments() {
        return instruments.all();
    }

    public List<Account> accounts() {
        return accountRegistry.all();
    }

    public Instrument requireInstrument(String symbol) {
        return instruments.find(symbol).orElseThrow(() -> new MatchingException(
                MatchingException.Code.UNKNOWN_INSTRUMENT,
                "unknown symbol " + symbol));
    }

    public Account requireAccount(String accountId) {
        String id = AccountIds.canonical(accountId);
        if (id == null) {
            throw new IllegalArgumentException("account id is required");
        }
        return accountRegistry.find(id).orElseThrow(() -> new MatchingException(
                MatchingException.Code.UNKNOWN_ACCOUNT,
                "unknown account " + id));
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
        String accountId = resolveAccount(command.accountId());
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
                sequence,
                accountId,
                command.prevention(),
                0
        );
        if (invalid.isPresent()) {
            return storeReject(instrument, incoming.reject(invalid.get()));
        }

        OrderBook book = book(instrument);
        List<Order> crossing = book.crossingOrders(incoming);
        SelfTradePlan plan = SelfTradePlan.plan(crossing, incoming);
        if (command.timeInForce() == TimeInForce.FOK && plan.filled() < incoming.quantity()) {
            return storeReject(instrument, incoming.reject(RejectReason.FOK_NOT_FILLABLE));
        }
        boolean takesLiquidityNow = command.type() == OrderType.MARKET || command.timeInForce() == TimeInForce.IOC;
        if (takesLiquidityNow && crossing.isEmpty()) {
            return storeReject(instrument, incoming.reject(RejectReason.NO_LIQUIDITY));
        }

        List<Trade> trades = new ArrayList<>();
        List<ExecutionReport> reports = new ArrayList<>();
        List<Position> changed = new ArrayList<>();
        orders.put(incoming.id(), incoming);
        rememberClient(incoming);
        book.noteSequence(sequence);
        reports.add(ExecutionReport.of(incoming, ExecType.NEW, 0, null, null, null, sequence));

        Order aggressor = applyPlan(book, instrument, incoming, plan, trades, reports, changed);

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
        publish(instrument, trades, reports, changed);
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
        MatchResult result = new MatchResult(
                cancelled,
                List.of(),
                List.of(ExecutionReport.of(cancelled, ExecType.CANCELLED, 0, null, null, "cancelled", sequence))
        );
        publish(requireInstrument(cancelled.symbol()), List.of(), result.reports(), List.of());
        return result;
    }

    public Optional<Order> find(long orderId) {
        return Optional.ofNullable(orders.get(orderId));
    }

    public List<Order> orders(String symbol, boolean workingOnly) {
        return orders(symbol, workingOnly, null);
    }

    public List<Order> orders(String symbol, boolean workingOnly, String accountId) {
        String canonical = requireInstrument(symbol).symbol();
        String account = accountId == null || accountId.isBlank() ? null : requireAccount(accountId).id();
        return orders.values().stream()
                .filter(order -> order.symbol().equals(canonical))
                .filter(order -> account == null || order.accountId().equals(account))
                .filter(order -> !workingOnly || order.isWorking())
                .sorted(Comparator.comparingLong(Order::id))
                .toList();
    }

    public List<Position> positions(String accountId) {
        return positionBook.forAccount(requireAccount(accountId).id());
    }

    public Optional<Position> position(String accountId, String symbol) {
        String account = requireAccount(accountId).id();
        String canonical = requireInstrument(symbol).symbol();
        return positionBook.find(account, canonical);
    }

    public List<Position> allPositions() {
        return positionBook.all();
    }

    public List<ExecutionReport> reports(String symbol, String accountId, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        String canonical = requireInstrument(symbol).symbol();
        String account = accountId == null || accountId.isBlank() ? null : requireAccount(accountId).id();
        ArrayDeque<ExecutionReport> ring = recentReports.get(canonical);
        if (ring == null || ring.isEmpty()) {
            return List.of();
        }
        ExecutionReport[] all = ring.toArray(ExecutionReport[]::new);
        List<ExecutionReport> newest = new ArrayList<>();
        for (int index = all.length - 1; index >= 0 && newest.size() < limit; index--) {
            ExecutionReport report = all[index];
            if (account == null || account.equals(report.accountId())) {
                newest.add(report);
            }
        }
        return List.copyOf(newest);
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

    /**
     * A copy of the book, the positions, and the id cursors.
     * Call it from the business-logic thread. The lists are not live views of the book.
     */
    public BookImage image() {
        List<Order> ordered = new ArrayList<>(orders.values());
        ordered.sort(Comparator.comparingLong(Order::id));
        List<SymbolBook> symbolBooks = new ArrayList<>();
        for (OrderBook book : books.values()) {
            symbolBooks.add(new SymbolBook(
                    book.symbol(),
                    book.sequence(),
                    book.restingIds(),
                    book.tradesOldestFirst()
            ));
        }
        symbolBooks.sort(Comparator.comparing(SymbolBook::symbol));
        return new BookImage(nextOrderId, nextTradeId, nextSequence, ordered, positionBook.all(), symbolBooks);
    }

    /**
     * Replaces an empty engine with a captured image. Later commands continue the
     * cursors, the price-time queues, and the positions. This does not publish a
     * market event: the image is already the book, not a new command.
     */
    public void install(BookImage image) {
        Objects.requireNonNull(image, "image");
        if (nextOrderId != 1 || nextTradeId != 1 || nextSequence != 1
                || !orders.isEmpty() || !books.isEmpty() || !positionBook.all().isEmpty()) {
            throw new IllegalStateException("the engine is not empty");
        }
        for (Order order : image.orders()) {
            knownInstrument(order.symbol());
            knownAccount(order.accountId());
        }
        for (Position position : image.positions()) {
            knownInstrument(position.symbol());
            knownAccount(position.accountId());
        }
        Map<Long, Order> byId = new HashMap<>();
        for (Order order : image.orders()) {
            orders.put(order.id(), order);
            rememberClient(order);
            byId.put(order.id(), order);
        }
        for (SymbolBook symbolBook : image.books()) {
            Instrument instrument = knownInstrument(symbolBook.symbol());
            List<Order> resting = new ArrayList<>(symbolBook.resting().size());
            for (long id : symbolBook.resting()) {
                Order order = byId.get(id);
                if (order == null) {
                    throw new IllegalArgumentException("resting id " + id + " is not an order");
                }
                resting.add(order);
            }
            book(instrument).restore(symbolBook.sequence(), symbolBook.trades(), resting);
        }
        positionBook.restore(image.positions());
        nextOrderId = image.nextOrderId();
        nextTradeId = image.nextTradeId();
        nextSequence = image.nextSequence();
    }

    private Instrument knownInstrument(String symbol) {
        return instruments.find(symbol).orElseThrow(
                () -> new IllegalArgumentException("unknown symbol " + symbol));
    }

    private Account knownAccount(String accountId) {
        return accountRegistry.find(accountId).orElseThrow(
                () -> new IllegalArgumentException("unknown account " + accountId));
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

    private String resolveAccount(String raw) {
        String id = raw == null || raw.isBlank() ? AccountIds.DESK : AccountIds.canonical(raw);
        if (id == null) {
            id = AccountIds.DESK;
        }
        if (accountRegistry.find(id).isEmpty()) {
            throw new MatchingException(
                    MatchingException.Code.UNKNOWN_ACCOUNT,
                    "unknown account " + id);
        }
        return id;
    }

    private Order applyPlan(
            OrderBook book,
            Instrument instrument,
            Order aggressor,
            SelfTradePlan plan,
            List<Trade> trades,
            List<ExecutionReport> reports,
            List<Position> changed
    ) {
        for (SelfTradePlan.Step step : plan.steps()) {
            aggressor = switch (step.action()) {
                case TRADE -> take(book, instrument, aggressor, step, trades, reports, changed);
                case CANCEL_RESTING -> {
                    cancelResting(book, step, reports);
                    yield aggressor;
                }
                case DECREMENT -> decrement(book, aggressor, step, reports);
                case STOP -> stopAggressor(book, aggressor, step, reports);
            };
        }
        return aggressor;
    }

    private Order take(
            OrderBook book,
            Instrument instrument,
            Order aggressor,
            SelfTradePlan.Step step,
            List<Trade> trades,
            List<ExecutionReport> reports,
            List<Position> changed
    ) {
        OrderBook.Take take = book.take(aggressor);
        if (take == null || take.resting().id() != step.restingOrderId() || take.quantity() != step.quantity()) {
            throw new IllegalStateException("self-trade plan did not match the book");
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
        changed.add(positionBook.apply(
                aggressor.accountId(),
                instrument.symbol(),
                aggressor.side(),
                take.priceTicks(),
                take.quantity(),
                tradeSequence));
        changed.add(positionBook.apply(
                take.resting().accountId(),
                instrument.symbol(),
                aggressor.side().opposite(),
                take.priceTicks(),
                take.quantity(),
                tradeSequence));
        return aggressor;
    }

    private void cancelResting(OrderBook book, SelfTradePlan.Step step, List<ExecutionReport> reports) {
        Order resting = orders.get(step.restingOrderId());
        if (resting == null || resting.leavesQuantity() != step.quantity() || !book.cancel(resting)) {
            throw new IllegalStateException("self-trade plan did not match the book");
        }
        Order prevented = resting.prevent(step.quantity());
        orders.put(prevented.id(), prevented);
        long sequence = nextSequence++;
        book.noteSequence(sequence);
        reports.add(ExecutionReport.of(
                prevented, ExecType.PREVENTED, step.quantity(), null, null, SelfTradePlan.RESTING_CANCELLED, sequence));
    }

    private Order decrement(OrderBook book, Order aggressor, SelfTradePlan.Step step, List<ExecutionReport> reports) {
        Order resting = orders.get(step.restingOrderId());
        if (resting == null || step.quantity() > resting.leavesQuantity() || step.quantity() > aggressor.leavesQuantity()) {
            throw new IllegalStateException("self-trade plan did not match the book");
        }
        Order updated = resting.prevent(step.quantity());
        if (updated.isWorking()) {
            book.replaceResting(resting, updated);
        } else if (!book.cancel(resting)) {
            throw new IllegalStateException("self-trade plan did not match the book");
        }
        orders.put(updated.id(), updated);
        aggressor = aggressor.prevent(step.quantity());
        orders.put(aggressor.id(), aggressor);
        long sequence = nextSequence++;
        book.noteSequence(sequence);
        reports.add(ExecutionReport.of(
                aggressor, ExecType.PREVENTED, step.quantity(), null, null, SelfTradePlan.DECREMENTED, sequence));
        reports.add(ExecutionReport.of(
                updated, ExecType.PREVENTED, step.quantity(), null, null, SelfTradePlan.DECREMENTED, sequence));
        return aggressor;
    }

    private Order stopAggressor(OrderBook book, Order aggressor, SelfTradePlan.Step step, List<ExecutionReport> reports) {
        if (aggressor.leavesQuantity() != step.quantity()) {
            throw new IllegalStateException("self-trade plan did not match the book");
        }
        long removed = aggressor.leavesQuantity();
        aggressor = aggressor.prevent(removed);
        orders.put(aggressor.id(), aggressor);
        long sequence = nextSequence++;
        book.noteSequence(sequence);
        reports.add(ExecutionReport.of(
                aggressor, ExecType.PREVENTED, removed, null, null, SelfTradePlan.AGGRESSOR_CANCELLED, sequence));
        return aggressor;
    }

    private MatchResult storeReject(Instrument instrument, Order rejected) {
        orders.put(rejected.id(), rejected);
        rememberClient(rejected);
        book(instrument).noteSequence(rejected.sequence());
        MatchResult result = new MatchResult(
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
        publish(instrument, List.of(), result.reports(), List.of());
        return result;
    }

    private void publish(
            Instrument instrument,
            List<Trade> trades,
            List<ExecutionReport> reports,
            List<Position> changed
    ) {
        remember(reports);
        DepthSnapshot depth = book(instrument).depth(MARKET_DEPTH);
        marketListener.onMarket(this, new MarketUpdate(
                instrument.symbol(),
                depth.sequence(),
                depth,
                trades,
                reports,
                latest(changed)
        ));
    }

    private void remember(List<ExecutionReport> reports) {
        for (ExecutionReport report : reports) {
            ArrayDeque<ExecutionReport> ring = recentReports.computeIfAbsent(report.symbol(), ignored -> new ArrayDeque<>());
            ring.addLast(report);
            while (ring.size() > MAX_REPORTS) {
                ring.removeFirst();
            }
        }
    }

    private static List<Position> latest(List<Position> changed) {
        Map<String, Position> byKey = new LinkedHashMap<>();
        for (Position position : changed) {
            byKey.put(position.accountId() + '\0' + position.symbol(), position);
        }
        return List.copyOf(byKey.values());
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
