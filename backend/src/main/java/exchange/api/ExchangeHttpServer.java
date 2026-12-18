package exchange.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import exchange.api.dto.ErrorDto;
import exchange.api.dto.LatencyReportDto;
import exchange.api.dto.OrderDto;
import exchange.api.dto.PlaceOrderRequest;
import exchange.api.dto.PositionDto;
import exchange.api.dto.PositionsDto;
import exchange.api.dto.ProbeRequest;
import exchange.domain.Instrument;
import exchange.domain.InstrumentRegistry;
import exchange.domain.NewOrder;
import exchange.domain.Position;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.PriceFormatException;
import exchange.domain.TimeInForce;
import exchange.durability.DurableException;
import exchange.engine.EngineGateway;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import exchange.journal.JournalClosedException;
import exchange.output.OutputStatus;
import exchange.perf.LatencyProbes;
import exchange.perf.ProbeBusyException;
import exchange.perf.ProbePlan;
import exchange.replicate.ReplicationException;
import exchange.snapshot.ExchangeSnapshot;
import exchange.snapshot.SnapshotMissingException;
import exchange.unmarshal.UnmarshalException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * REST ingress for the matching engine. The JDK server is multi-threaded.
 * Order entry and cancel are claimed on the input ring. Reads still run on that same consumer,
 * so the book stays single-threaded.
 */
public final class ExchangeHttpServer implements AutoCloseable {
    public static final int MAX_BODY_BYTES = 65_536;
    private static final int DEFAULT_DEPTH = 15;
    private static final int DEFAULT_TRADE_LIMIT = 50;

    private final HttpServer server;
    private final EngineGateway gateway;
    private final boolean ownsGateway;
    private final Supplier<OutputStatus> output;
    private final LatencyProbes probes = new LatencyProbes();
    private final ViewMapper views = new ViewMapper();

    public static ExchangeHttpServer start(int port) throws IOException {
        return start(port, EngineGateway.create(), true, null);
    }

    public static ExchangeHttpServer start(int port, EngineGateway gateway) throws IOException {
        return start(port, gateway, true, null);
    }

    /** The caller owns the gateway and will close it after this server stops. */
    public static ExchangeHttpServer startShared(int port, EngineGateway gateway) throws IOException {
        return start(port, gateway, false, null);
    }

    /**
     * The output cursor is read without entering the input ring. A null supplier means this
     * process has no output ring, and {@code GET /api/v1/output} answers 404.
     */
    public static ExchangeHttpServer startShared(
            int port,
            EngineGateway gateway,
            Supplier<OutputStatus> output
    ) throws IOException {
        return start(port, gateway, false, output);
    }

    private static ExchangeHttpServer start(
            int port,
            EngineGateway gateway,
            boolean ownsGateway,
            Supplier<OutputStatus> output
    ) throws IOException {
        ExchangeHttpServer http = new ExchangeHttpServer(port, gateway, ownsGateway, output);
        http.server.start();
        return http;
    }

    private ExchangeHttpServer(
            int port,
            EngineGateway gateway,
            boolean ownsGateway,
            Supplier<OutputStatus> output
    ) throws IOException {
        this.gateway = gateway;
        this.ownsGateway = ownsGateway;
        this.output = output;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.createContext("/", this::handle);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
        if (ownsGateway) {
            gateway.close();
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("OPTIONS".equals(method)) {
                writeEmpty(exchange, 204);
                return;
            }
            if ("/health".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                writeJson(exchange, 200, Map.of("status", "ok"));
                return;
            }
            if ("/api/v1/instruments".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                writeJson(exchange, 200, gateway.execute(engine ->
                        engine.instruments().stream().map(views::instrument).toList()));
                return;
            }
            if ("/api/v1/ingress".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                ingress(exchange);
                return;
            }
            if ("/api/v1/output".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                output(exchange);
                return;
            }
            if ("/api/v1/replication".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                replication(exchange);
                return;
            }
            if ("/api/v1/unmarshal".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                writeJson(exchange, 200, views.unmarshal(gateway.unmarshalStatus(), gateway.instruments()));
                return;
            }
            if ("/api/v1/journal/replay".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                writeJson(exchange, 200, views.replay(gateway.replayJournal()));
                return;
            }
            if ("/api/v1/journal".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                journal(exchange);
                return;
            }
            if ("/api/v1/snapshots".equals(path) || path.startsWith("/api/v1/snapshots/")) {
                snapshots(exchange, method, path);
                return;
            }
            if ("/api/v1/durability".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                writeJson(exchange, 200, views.durability(gateway.durability()));
                return;
            }
            if ("/api/v1/latency".equals(path)) {
                latency(exchange, method);
                return;
            }
            if ("/api/v1/accounts".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                writeJson(exchange, 200, gateway.execute(engine ->
                        engine.accounts().stream().map(views::account).toList()));
                return;
            }
            if ("/api/v1/positions".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                positions(exchange);
                return;
            }
            if ("/api/v1/orders".equals(path)) {
                if ("POST".equals(method)) {
                    place(exchange);
                    return;
                }
                if ("GET".equals(method)) {
                    listOrders(exchange);
                    return;
                }
                methodNotAllowed(exchange);
                return;
            }
            if (path.startsWith("/api/v1/orders/")) {
                String idText = path.substring("/api/v1/orders/".length());
                if (idText.isEmpty() || idText.indexOf('/') >= 0) {
                    writeError(exchange, 404, "NOT_FOUND", "no such route");
                    return;
                }
                long id = orderId(idText);
                if ("GET".equals(method)) {
                    getOrder(exchange, id);
                    return;
                }
                if ("DELETE".equals(method)) {
                    cancel(exchange, id);
                    return;
                }
                methodNotAllowed(exchange);
                return;
            }
            if (path.startsWith("/api/v1/books/")) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                book(exchange, path.substring("/api/v1/books/".length()));
                return;
            }
            if ("/api/v1/trades".equals(path)) {
                if (!"GET".equals(method)) {
                    methodNotAllowed(exchange);
                    return;
                }
                trades(exchange);
                return;
            }
            writeError(exchange, 404, "NOT_FOUND", "no such route");
        } catch (MatchingException ex) {
            int status = switch (ex.code()) {
                case UNKNOWN_INSTRUMENT, UNKNOWN_ORDER, UNKNOWN_ACCOUNT -> 404;
                case DUPLICATE_CLIENT_ORDER_ID, ORDER_NOT_WORKING -> 409;
            };
            writeError(exchange, status, ex.code().name(), ex.getMessage());
        } catch (PriceFormatException ex) {
            writeError(exchange, 400, "INVALID_PRICE", ex.getMessage());
        } catch (JsonProcessingException ex) {
            writeError(exchange, 400, "BAD_REQUEST", "request body is not valid JSON");
        } catch (IllegalArgumentException ex) {
            writeError(exchange, 400, "BAD_REQUEST", ex.getMessage());
        } catch (SnapshotMissingException ex) {
            writeError(exchange, 404, "UNKNOWN_SNAPSHOT", ex.getMessage());
        } catch (ReplicationException ex) {
            writeError(exchange, 503, ex.reason().name(), ex.getMessage());
        } catch (DurableException | JournalClosedException ex) {
            writeError(exchange, 503, "DURABLE", ex.getMessage());
        } catch (UnmarshalException ex) {
            writeError(exchange, 409, ex.reason().name(), ex.getMessage());
        } catch (Exception ex) {
            ex.printStackTrace();
            writeError(exchange, 500, "INTERNAL", "unexpected error");
        }
    }

    private void place(HttpExchange exchange) throws IOException {
        PlaceOrderRequest request = Json.mapper().readValue(readBody(exchange), PlaceOrderRequest.class);
        if (request == null) {
            throw new IllegalArgumentException("request body is required");
        }
        Prepared prepared = gateway.execute(engine -> prepare(engine, request));
        MatchResult result = gateway.submit(prepared.command());
        int status = result.order().status() == OrderStatus.REJECTED ? 422 : 201;
        writeJson(exchange, status, views.place(result, prepared.instrument()));
    }

    private void ingress(HttpExchange exchange) throws IOException {
        writeJson(exchange, 200, gateway.status());
    }

    private void output(HttpExchange exchange) throws IOException {
        Supplier<OutputStatus> cursor = this.output;
        if (cursor == null) {
            writeError(exchange, 404, "NOT_FOUND", "output ring is not attached");
            return;
        }
        writeJson(exchange, 200, cursor.get());
    }

    private void replication(HttpExchange exchange) throws IOException {
        int limit = intParam(query(exchange), "limit", 8, 1, 40);
        writeJson(exchange, 200, views.replication(gateway.replicationStatus(), limit));
    }

    private void snapshots(HttpExchange exchange, String method, String path) throws IOException {
        if ("/api/v1/snapshots".equals(path)) {
            if ("GET".equals(method)) {
                writeJson(exchange, 200, views.snapshots(gateway.snapshotCatalog()));
                return;
            }
            if ("POST".equals(method)) {
                writeJson(exchange, 201, views.snapshot(gateway.takeSnapshot(), gateway.instruments()));
                return;
            }
            methodNotAllowed(exchange);
            return;
        }
        String rest = path.substring("/api/v1/snapshots/".length());
        boolean check = false;
        if (rest.endsWith("/check")) {
            check = true;
            rest = rest.substring(0, rest.length() - "/check".length());
        }
        if (rest.isEmpty() || rest.indexOf('/') >= 0) {
            writeError(exchange, 404, "NOT_FOUND", "no such route");
            return;
        }
        long id = snapshotId(rest);
        if (check) {
            if (!"GET".equals(method)) {
                methodNotAllowed(exchange);
                return;
            }
            writeJson(exchange, 200, views.snapshotCheck(gateway.checkSnapshot(id)));
            return;
        }
        if (!"GET".equals(method)) {
            methodNotAllowed(exchange);
            return;
        }
        ExchangeSnapshot shot = gateway.snapshot(id).orElseThrow(() -> new SnapshotMissingException(id));
        writeJson(exchange, 200, views.snapshot(shot, gateway.instruments()));
    }

    /**
     * The report is the last private probe. GET does not enter the live ring.
     * POST starts another private probe and returns before that probe finishes.
     */
    private void latency(HttpExchange exchange, String method) throws IOException {
        if ("GET".equals(method)) {
            writeJson(exchange, 200, LatencyReportDto.of(probes.latest(), probes.running()));
            return;
        }
        if (!"POST".equals(method)) {
            methodNotAllowed(exchange);
            return;
        }
        ProbePlan plan = probePlan(readBytes(exchange));
        if (InstrumentRegistry.defaults().find(plan.symbol()).isEmpty()) {
            throw new MatchingException(
                    MatchingException.Code.UNKNOWN_INSTRUMENT,
                    "unknown symbol " + plan.symbol()
            );
        }
        try {
            probes.start(plan);
        } catch (ProbeBusyException busy) {
            writeError(exchange, 409, "PROBE_BUSY", busy.getMessage());
            return;
        }
        writeJson(exchange, 202, LatencyReportDto.of(probes.latest(), probes.running()));
    }

    private static ProbePlan probePlan(byte[] body) throws IOException {
        if (body.length == 0) {
            return ProbePlan.defaults();
        }
        ProbeRequest request = Json.mapper().readValue(body, ProbeRequest.class);
        if (request == null) {
            return ProbePlan.defaults();
        }
        return request.plan();
    }

    private void journal(HttpExchange exchange) throws IOException {
        Map<String, String> query = query(exchange);
        int limit = intParam(query, "limit", 40, 1, 200);
        String symbol = blankToNull(query.get("symbol"));
        writeJson(exchange, 200, views.journal(gateway.journalSnapshot(), gateway.instruments(), limit, symbol));
    }

    private Prepared prepare(MatchingEngine engine, PlaceOrderRequest request) {
        NewOrder command = toCommand(engine, request);
        return new Prepared(command, engine.requireInstrument(command.symbol()));
    }

    private void listOrders(HttpExchange exchange) throws IOException {
        Map<String, String> query = query(exchange);
        String symbol = required(query, "symbol");
        boolean workingOnly = Boolean.parseBoolean(query.getOrDefault("working", "false"));
        String account = blankToNull(query.get("account"));
        writeJson(exchange, 200, gateway.execute(engine -> {
            Instrument instrument = engine.requireInstrument(symbol);
            return views.orders(instrument.symbol(), engine.orders(symbol, workingOnly, account), instrument);
        }));
    }

    private void positions(HttpExchange exchange) throws IOException {
        Map<String, String> query = query(exchange);
        String account = required(query, "account");
        String symbol = blankToNull(query.get("symbol"));
        writeJson(exchange, 200, gateway.execute(engine -> {
            String accountId = engine.requireAccount(account).id();
            List<Position> found = symbol == null
                    ? engine.positions(accountId)
                    : engine.position(accountId, symbol).map(List::of).orElse(List.of());
            return new PositionsDto(accountId, found.stream().map(position -> viewPosition(engine, position)).toList());
        }));
    }

    private PositionDto viewPosition(MatchingEngine engine, Position position) {
        Instrument instrument = engine.requireInstrument(position.symbol());
        Long last = engine.trades(position.symbol(), 1).stream().findFirst().map(trade -> trade.priceTicks()).orElse(null);
        return views.position(position, instrument, engine.depth(position.symbol(), 1), last);
    }

    private void getOrder(HttpExchange exchange, long id) throws IOException {
        OrderDto dto = gateway.execute(engine -> engine.find(id)
                .map(order -> views.order(order, engine.requireInstrument(order.symbol())))
                .orElse(null));
        if (dto == null) {
            writeError(exchange, 404, "UNKNOWN_ORDER", "order " + id + " does not exist");
            return;
        }
        writeJson(exchange, 200, dto);
    }

    private void cancel(HttpExchange exchange, long id) throws IOException {
        MatchResult result = gateway.cancel(id);
        OrderDto dto = gateway.execute(engine ->
                views.order(result.order(), engine.requireInstrument(result.order().symbol())));
        writeJson(exchange, 200, dto);
    }

    private void book(HttpExchange exchange, String rawSymbol) throws IOException {
        String symbol = decode(rawSymbol);
        if (symbol.isBlank() || symbol.indexOf('/') >= 0) {
            writeError(exchange, 404, "NOT_FOUND", "no such book");
            return;
        }
        int depth = intParam(query(exchange), "depth", DEFAULT_DEPTH, 1, 100);
        writeJson(exchange, 200, gateway.execute(engine -> {
            Instrument instrument = engine.requireInstrument(symbol);
            return views.depth(engine.depth(symbol, depth), instrument);
        }));
    }

    private void trades(HttpExchange exchange) throws IOException {
        Map<String, String> query = query(exchange);
        String symbol = required(query, "symbol");
        int limit = intParam(query, "limit", DEFAULT_TRADE_LIMIT, 1, 200);
        writeJson(exchange, 200, gateway.execute(engine -> {
            Instrument instrument = engine.requireInstrument(symbol);
            return engine.trades(symbol, limit).stream().map(trade -> views.trade(trade, instrument)).toList();
        }));
    }

    private static NewOrder toCommand(MatchingEngine engine, PlaceOrderRequest request) {
        if (request.symbol() == null || request.symbol().isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (request.side() == null) {
            throw new IllegalArgumentException("side is required");
        }
        if (request.type() == null) {
            throw new IllegalArgumentException("type is required");
        }
        if (request.quantity() == null) {
            throw new IllegalArgumentException("quantity is required");
        }
        Instrument instrument = engine.requireInstrument(request.symbol());
        TimeInForce timeInForce = request.timeInForce() == null ? TimeInForce.GTC : request.timeInForce();
        boolean pricePresent = request.price() != null && !request.price().isBlank();
        Long ticks = pricePresent ? Price.parse(request.price(), instrument.priceScale()) : null;
        if (request.type() == OrderType.MARKET && pricePresent) {
            throw new PriceFormatException("market orders must not include a price");
        }
        if (request.type() == OrderType.LIMIT && !pricePresent) {
            throw new PriceFormatException("limit orders require a price");
        }
        return new NewOrder(
                instrument.symbol(),
                request.side(),
                request.type(),
                timeInForce,
                ticks,
                request.quantity(),
                request.clientOrderId(),
                request.accountId(),
                request.prevention()
        );
    }

    private static byte[] readBody(HttpExchange exchange) throws IOException {
        byte[] body = readBytes(exchange);
        if (body.length == 0) {
            throw new IllegalArgumentException("request body is required");
        }
        return body;
    }

    private static byte[] readBytes(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) >= 0) {
                total += read;
                if (total > MAX_BODY_BYTES) {
                    throw new IllegalArgumentException("request body is too large");
                }
                if (read > 0) {
                    out.write(buffer, 0, read);
                }
            }
            return out.toByteArray();
        }
    }

    private static long snapshotId(String raw) {
        try {
            long id = Long.parseLong(raw);
            if (id <= 0) {
                throw new IllegalArgumentException("snapshot id must be positive");
            }
            return id;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("snapshot id must be an integer");
        }
    }

    private static long orderId(String raw) {
        try {
            long id = Long.parseLong(raw);
            if (id <= 0) {
                throw new IllegalArgumentException("order id must be positive");
            }
            return id;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("order id must be an integer");
        }
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }

    private static String required(Map<String, String> query, String name) {
        String value = query.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    private static int intParam(Map<String, String> query, String name, int fallback, int min, int max) {
        String raw = query.get(name);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(raw);
            if (value < min || value > max) {
                throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
            }
            return value;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(name + " must be an integer");
        }
    }

    private static Map<String, String> query(HttpExchange exchange) {
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (String part : raw.split("&")) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            String key = decode(eq < 0 ? part : part.substring(0, eq));
            String value = decode(eq < 0 ? "" : part.substring(eq + 1));
            params.put(key, value);
        }
        return params;
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private void methodNotAllowed(HttpExchange exchange) throws IOException {
        writeError(exchange, 405, "METHOD_NOT_ALLOWED", "method is not allowed");
    }

    private void writeError(HttpExchange exchange, int status, String code, String message) throws IOException {
        writeJson(exchange, status, new ErrorDto(code, message));
    }

    private void writeEmpty(HttpExchange exchange, int status) throws IOException {
        applyHeaders(exchange, false);
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    private void writeJson(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = Json.mapper().writeValueAsBytes(body);
        applyHeaders(exchange, true);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void applyHeaders(HttpExchange exchange, boolean json) {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
        headers.set("Access-Control-Allow-Headers", "Content-Type, Accept");
        headers.set("Cache-Control", "no-store");
        if (json) {
            headers.set("Content-Type", "application/json; charset=utf-8");
        }
    }

    /** The parsed command and the instrument used to format its prices. Both are immutable. */
    private record Prepared(NewOrder command, Instrument instrument) {
    }
}
