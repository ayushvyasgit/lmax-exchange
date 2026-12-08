package exchange.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeHttpServerTest {
    private ExchangeHttpServer server;
    private HttpClient client;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        server = ExchangeHttpServer.start(0);
        client = HttpClient.newHttpClient();
        base = "http://127.0.0.1:" + server.port();
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void healthAndInstrumentsDescribeThePit() throws Exception {
        HttpResult health = get("/health");
        assertEquals(200, health.status());
        assertEquals("ok", health.body().get("status").asText());
        assertEquals("*", health.accessControl());

        HttpResult instruments = get("/api/v1/instruments");
        assertEquals(200, instruments.status());
        assertEquals(3, instruments.body().size());
        assertEquals("BTC-USD", instruments.body().get(0).get("symbol").asText());
        assertEquals(10, instruments.body().get(2).get("tickSize").asLong());
        assertEquals("XAU-USD", instruments.body().get(2).get("symbol").asText());
    }

    @Test
    void anEmptyBookIsAStableSnapshot() throws Exception {
        HttpResult book = get("/api/v1/books/btc-usd");
        assertEquals(200, book.status());
        assertEquals("BTC-USD", book.body().get("symbol").asText());
        assertEquals(0, book.body().get("sequence").asLong());
        assertEquals(0, book.body().get("bids").size());
        assertEquals(0, book.body().get("asks").size());
        assertEquals(404, get("/api/v1/books/DOGE-USD").status());
        assertEquals(400, get("/api/v1/books/BTC-USD?depth=0").status());
        assertEquals(400, get("/api/v1/trades").status());
    }

    @Test
    void placeCrossCancelAndReadBackTheOrder() throws Exception {
        HttpResult rested = post("/api/v1/orders", order("SELL", "LIMIT", "100.50", 4, "maker"));
        assertEquals(201, rested.status());
        assertEquals("NEW", rested.body().get("order").get("status").asText());
        assertEquals("100.50", rested.body().get("order").get("price").asText());
        assertEquals(4, rested.body().get("order").get("leavesQuantity").asInt());
        long makerId = rested.body().get("order").get("id").asLong();

        HttpResult book = get("/api/v1/books/BTC-USD?depth=5");
        assertEquals("100.50", book.body().get("asks").get(0).get("price").asText());
        assertEquals(4, book.body().get("asks").get(0).get("quantity").asInt());
        assertEquals(1, book.body().get("asks").get(0).get("orderCount").asInt());
        assertTrue(book.body().get("sequence").asLong() > 0);

        HttpResult aggressor = post("/api/v1/orders", order("buy", "LIMIT", "101.00", 4, "taker"));
        assertEquals(201, aggressor.status());
        assertEquals("FILLED", aggressor.body().get("order").get("status").asText());
        assertEquals(1, aggressor.body().get("trades").size());
        assertEquals("100.50", aggressor.body().get("trades").get(0).get("price").asText());
        assertEquals("BUY", aggressor.body().get("trades").get(0).get("aggressorSide").asText());
        assertEquals(makerId, aggressor.body().get("trades").get(0).get("restingOrderId").asLong());
        assertEquals("TRADE", aggressor.body().get("reports").get(1).get("execType").asText());

        HttpResult tape = get("/api/v1/trades?symbol=BTC-USD&limit=10");
        assertEquals(200, tape.status());
        assertEquals("100.50", tape.body().get(0).get("price").asText());
        assertEquals(0, get("/api/v1/books/BTC-USD").body().get("asks").size());

        HttpResult working = get("/api/v1/orders?symbol=BTC-USD&working=true");
        assertEquals(0, working.body().get("orders").size());
        HttpResult all = get("/api/v1/orders?symbol=BTC-USD");
        assertEquals(2, all.body().get("orders").size());

        HttpResult fetched = get("/api/v1/orders/" + makerId);
        assertEquals(200, fetched.status());
        assertEquals("FILLED", fetched.body().get("status").asText());
        assertEquals(4, fetched.body().get("executedQuantity").asInt());
    }

    @Test
    void cancelRemovesARestingOrder() throws Exception {
        long id = post("/api/v1/orders", order("BUY", "LIMIT", "99.00", 3, null))
                .body().get("order").get("id").asLong();

        HttpResult cancelled = delete("/api/v1/orders/" + id);
        assertEquals(200, cancelled.status());
        assertEquals("CANCELLED", cancelled.body().get("status").asText());
        assertEquals(3, cancelled.body().get("leavesQuantity").asInt());
        assertEquals(0, get("/api/v1/books/BTC-USD").body().get("bids").size());
        assertEquals(409, delete("/api/v1/orders/" + id).status());
        assertEquals(404, delete("/api/v1/orders/9999").status());
        assertEquals(400, get("/api/v1/orders/nope").status());
    }

    @Test
    void rejectsBadPricesDuplicatesAndOrdersThatMustNotPrint() throws Exception {
        assertEquals(400, post("/api/v1/orders", order("BUY", "LIMIT", "100.501", 1, null)).status());
        assertEquals("INVALID_PRICE", post("/api/v1/orders", order("BUY", "LIMIT", "nope", 1, null)).body().get("code").asText());
        assertEquals(400, post("/api/v1/orders", "{\"symbol\":\"BTC-USD\",\"side\":\"BUY\",\"type\":\"LIMIT\",\"quantity\":1}").status());
        assertEquals(400, post("/api/v1/orders", "").status());
        assertEquals(400, post("/api/v1/orders", "{").status());
        assertEquals(404, post("/api/v1/orders", order("DOGE-USD", "BUY", "LIMIT", "1.00", 1, null)).status());

        HttpResult marketWithPrice = post("/api/v1/orders",
                "{\"symbol\":\"BTC-USD\",\"side\":\"BUY\",\"type\":\"MARKET\",\"price\":\"100.00\",\"quantity\":1}");
        assertEquals(400, marketWithPrice.status());
        assertEquals("INVALID_PRICE", marketWithPrice.body().get("code").asText());

        assertEquals(201, post("/api/v1/orders", order("SELL", "LIMIT", "100.00", 2, "once")).status());
        HttpResult duplicate = post("/api/v1/orders", order("SELL", "LIMIT", "101.00", 2, "once"));
        assertEquals(409, duplicate.status());
        assertEquals("DUPLICATE_CLIENT_ORDER_ID", duplicate.body().get("code").asText());

        HttpResult fok = post("/api/v1/orders", """
                {"symbol":"BTC-USD","side":"BUY","type":"LIMIT","timeInForce":"FOK","price":"100.00","quantity":5,"clientOrderId":"kill"}
                """);
        assertEquals(422, fok.status());
        assertEquals("REJECTED", fok.body().get("order").get("status").asText());
        assertEquals("FOK_NOT_FILLABLE", fok.body().get("order").get("rejectReason").asText());
        assertEquals(0, fok.body().get("trades").size());
        assertEquals(2, get("/api/v1/books/BTC-USD").body().get("asks").get(0).get("quantity").asInt());
    }

    @Test
    void goldRejectsAnOffTickPriceAndAcceptsTheTick() throws Exception {
        HttpResult offTick = post("/api/v1/orders", order("XAU-USD", "BUY", "LIMIT", "2650.05", 1, null));
        assertEquals(422, offTick.status());
        assertEquals("INVALID_PRICE", offTick.body().get("order").get("rejectReason").asText());

        HttpResult onTick = post("/api/v1/orders", order("XAU-USD", "BUY", "LIMIT", "2650.10", 1, null));
        assertEquals(201, onTick.status());
        assertEquals("2650.10", get("/api/v1/books/XAU-USD").body().get("bids").get(0).get("price").asText());
        assertEquals(0, get("/api/v1/books/BTC-USD").body().get("bids").size());
    }

    @Test
    void marketOrderSweepsAndReportsTheMakerPrice() throws Exception {
        post("/api/v1/orders", order("SELL", "LIMIT", "100.00", 1, "a"));
        post("/api/v1/orders", order("SELL", "LIMIT", "101.00", 1, "b"));
        HttpResult market = post("/api/v1/orders",
                "{\"symbol\":\"BTC-USD\",\"side\":\"BUY\",\"type\":\"MARKET\",\"timeInForce\":\"IOC\",\"quantity\":2}");

        assertEquals(201, market.status());
        assertEquals("FILLED", market.body().get("order").get("status").asText());
        assertTrue(market.body().get("order").get("price").isNull());
        assertEquals("100.00", market.body().get("trades").get(0).get("price").asText());
        assertEquals("101.00", market.body().get("trades").get(1).get("price").asText());
    }

    @Test
    void unknownJsonFieldsAreIgnoredAndOptionsPreflightIsOpen() throws Exception {
        ObjectNode json = (ObjectNode) Json.mapper().readTree(order("BUY", "LIMIT", "50.00", 1, "extra"));
        json.put("note", "desk");
        HttpResult placed = post("/api/v1/orders", json.toString());
        assertEquals(201, placed.status());

        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/api/v1/orders"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(204, response.statusCode());
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElseThrow());
        assertEquals(405, post("/health", "{}").status());
        assertEquals(404, get("/api/v1/missing").status());
    }

    @Test
    void ingressDescribesTheRingAfterAnOrderIsClaimed() throws Exception {
        HttpResult placed = post("/api/v1/orders", order("BUY", "LIMIT", "100.00", 1, "ring"));
        assertEquals(201, placed.status());
        long orderId = placed.body().get("order").get("id").asLong();
        long engineSequence = placed.body().get("order").get("sequence").asLong();

        HttpResult ingress = get("/api/v1/ingress");
        assertEquals(200, ingress.status());
        assertEquals("*", ingress.accessControl());
        assertEquals(1024, ingress.body().get("capacity").asInt());
        assertEquals(1024, ingress.body().get("occupancy").asText().length());
        assertEquals("blocking", ingress.body().get("waitStrategy").asText());
        assertTrue(ingress.body().get("running").asBoolean());
        assertTrue(ingress.body().get("entered").asLong() >= 1);
        assertEquals("ENTER", ingress.body().get("lastKind").asText());
        assertEquals("BTC-USD", ingress.body().get("lastSymbol").asText());
        assertEquals("NEW", ingress.body().get("lastStatus").asText());
        assertEquals(orderId, ingress.body().get("lastOrderId").asLong());
        assertEquals(engineSequence, ingress.body().get("lastEngineSequence").asLong());
        assertEquals(ingress.body().get("published").asLong(), ingress.body().get("processed").asLong());
        assertEquals(ingress.body().get("capacity").asLong(),
                ingress.body().get("free").asLong() + ingress.body().get("behind").asLong());
        assertEquals(405, post("/api/v1/ingress", "{}").status());
    }

    @Test
    void concurrentPostsCannotTearTheLevelQuantity() throws Exception {
        int count = 10;
        ExecutorService pool = Executors.newFixedThreadPool(count);
        List<Future<Integer>> statuses = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = i;
            statuses.add(pool.submit(() -> post(
                    "/api/v1/orders",
                    order("BUY", "LIMIT", "100.00", 1, "c-" + index)
            ).status()));
        }
        for (Future<Integer> status : statuses) {
            assertEquals(201, status.get());
        }
        pool.shutdown();
        JsonNode level = get("/api/v1/books/BTC-USD").body().get("bids").get(0);
        assertEquals(count, level.get("quantity").asInt());
        assertEquals(count, level.get("orderCount").asInt());
    }

    private HttpResult get(String path) throws Exception {
        return send("GET", path, null);
    }

    private HttpResult post(String path, String json) throws Exception {
        return send("POST", path, json);
    }

    private HttpResult delete(String path) throws Exception {
        return send("DELETE", path, null);
    }

    private HttpResult send(String method, String path, String json) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path));
        if (json == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(json));
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode body = response.body() == null || response.body().isBlank()
                ? null
                : Json.mapper().readTree(response.body());
        return new HttpResult(
                response.statusCode(),
                body,
                response.headers().firstValue("Access-Control-Allow-Origin").orElse(null)
        );
    }

    private static String order(String symbol, String side, String type, String price, long quantity, String clientOrderId) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", symbol);
        node.put("side", side);
        node.put("type", type);
        node.put("timeInForce", "GTC");
        if (price != null) {
            node.put("price", price);
        }
        node.put("quantity", quantity);
        if (clientOrderId != null) {
            node.put("clientOrderId", clientOrderId);
        }
        return node.toString();
    }

    private static String order(String side, String type, String price, long quantity, String clientOrderId) {
        return order("BTC-USD", side, type, price, quantity, clientOrderId);
    }

    private record HttpResult(int status, JsonNode body, String accessControl) {
    }
}
