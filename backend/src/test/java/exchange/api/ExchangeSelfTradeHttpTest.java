package exchange.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import exchange.engine.SelfTradePlan;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeSelfTradeHttpTest {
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
    void anOmittedModeAllowsTheTradeAndIsEchoed() throws Exception {
        assertEquals(201, post(order("SELL", "100.00", 2, "offer", "DESK", null)).status());
        HttpResult taken = post(order("BUY", "100.00", 2, "lift", "TAKER", null));
        assertEquals(201, taken.status());
        assertEquals("FILLED", taken.body().get("order").get("status").asText());
        assertEquals("ALLOW", taken.body().get("order").get("prevention").asText());
        assertEquals(0, taken.body().get("order").get("preventedQuantity").asInt());
        assertEquals(1, taken.body().get("trades").size());
        assertEquals("ALLOW", taken.body().get("reports").get(0).get("prevention").asText());
        assertEquals("ALLOW", get("/api/v1/journal?limit=1").body().get("entries").get(0).get("prevention").asText());
        assertEquals("ALLOW", get("/api/v1/unmarshal").body().get("command").get("prevention").asText());
        assertTrue(!get("/api/v1/journal?limit=1").body().get("entries").get(0).get("line").asText().endsWith(" ALLOW"));
    }

    @Test
    void cancelRestingIsOnTheOrderTheReportAndTheJournalLine() throws Exception {
        assertEquals(201, post(order("SELL", "100.00", 2, "own", "DESK", null)).status());
        assertEquals(201, post(order("SELL", "101.00", 3, "other", "TAKER", null)).status());

        HttpResult hit = post(order("BUY", "101.00", 4, "lift", "DESK", "CANCEL_RESTING"));
        assertEquals(201, hit.status());
        JsonNode order = hit.body().get("order");
        assertEquals("PARTIALLY_FILLED", order.get("status").asText());
        assertEquals("CANCEL_RESTING", order.get("prevention").asText());
        assertEquals(1, order.get("leavesQuantity").asInt());
        assertEquals(3, order.get("executedQuantity").asInt());
        assertEquals(0, order.get("preventedQuantity").asInt());
        assertEquals(1, hit.body().get("trades").size());
        assertEquals("101.00", hit.body().get("trades").get(0).get("price").asText());

        JsonNode prevented = hit.body().get("reports").get(1);
        assertEquals("PREVENTED", prevented.get("execType").asText());
        assertEquals("CANCELLED", prevented.get("orderStatus").asText());
        assertEquals(2, prevented.get("lastQuantity").asInt());
        assertEquals(2, prevented.get("preventedQuantity").asInt());
        assertEquals(SelfTradePlan.RESTING_CANCELLED, prevented.get("text").asText());
        assertTrue(prevented.get("lastPrice").isNull());

        JsonNode book = get("/api/v1/books/BTC-USD?depth=5").body();
        assertEquals(1, book.get("bids").size());
        assertEquals(1, book.get("bids").get(0).get("quantity").asInt());
        assertEquals(0, book.get("asks").size());

        JsonNode newest = get("/api/v1/journal?limit=1").body().get("entries").get(0);
        assertEquals("CANCEL_RESTING", newest.get("prevention").asText());
        assertTrue(newest.get("line").asText().endsWith(" CANCEL_RESTING"));
        assertEquals("CANCEL_RESTING", get("/api/v1/unmarshal").body().get("command").get("prevention").asText());

        JsonNode working = get("/api/v1/orders?symbol=BTC-USD&working=true&account=DESK").body().get("orders");
        assertEquals(1, working.size());
        assertEquals("CANCEL_RESTING", working.get(0).get("prevention").asText());
        assertEquals(1, working.get(0).get("leavesQuantity").asInt());
    }

    @Test
    void decrementRemovesTheOverlapAndLeavesTheRestingOrderWorking() throws Exception {
        assertEquals(201, post(order("SELL", "100.00", 10, "own", "DESK", "DECREMENT")).status());
        HttpResult hit = post(order("BUY", "100.00", 4, "lift", "DESK", "decrement"));
        assertEquals(201, hit.status());
        assertEquals(0, hit.body().get("trades").size());
        assertEquals("CANCELLED", hit.body().get("order").get("status").asText());
        assertEquals(4, hit.body().get("order").get("preventedQuantity").asInt());
        assertEquals("DECREMENT", hit.body().get("order").get("prevention").asText());

        JsonNode asks = get("/api/v1/books/BTC-USD?depth=5").body().get("asks");
        assertEquals(1, asks.size());
        assertEquals(6, asks.get(0).get("quantity").asInt());
        assertEquals(1, asks.get(0).get("orderCount").asInt());

        JsonNode resting = get("/api/v1/orders?symbol=BTC-USD&working=true").body().get("orders").get(0);
        assertEquals(4, resting.get("preventedQuantity").asInt());
        assertEquals(6, resting.get("leavesQuantity").asInt());
        assertEquals(0, get("/api/v1/trades?symbol=BTC-USD").body().size());
        assertEquals(0, get("/api/v1/positions?account=DESK&symbol=BTC-USD").body().get("positions").size());
    }

    @Test
    void aFillOrKillThatCannotPrintIsRejectedAndTheBookStays() throws Exception {
        assertEquals(201, post(order("SELL", "100.00", 5, "own", "DESK", null)).status());
        assertEquals(201, post(order("SELL", "100.00", 5, "other", "TAKER", null)).status());

        HttpResult rejected = post(fok("BUY", "100.00", 6, "DESK", "DECREMENT"));
        assertEquals(422, rejected.status());
        assertEquals("REJECTED", rejected.body().get("order").get("status").asText());
        assertEquals("FOK_NOT_FILLABLE", rejected.body().get("order").get("rejectReason").asText());
        assertEquals("DECREMENT", rejected.body().get("order").get("prevention").asText());
        assertEquals(0, rejected.body().get("trades").size());

        JsonNode asks = get("/api/v1/books/BTC-USD?depth=5").body().get("asks");
        assertEquals(1, asks.size());
        assertEquals(10, asks.get(0).get("quantity").asInt());
        assertEquals(2, asks.get(0).get("orderCount").asInt());
    }

    @Test
    void anUnknownModeIsRejectedBeforeTheBookChanges() throws Exception {
        HttpResult bad = post(order("BUY", "100.00", 1, "bad", "DESK", "CANCEL"));
        assertEquals(400, bad.status());
        assertEquals("BAD_REQUEST", bad.body().get("code").asText());
        assertEquals(0, get("/api/v1/journal?limit=5").body().get("appended").asInt());
        assertEquals(0, get("/api/v1/books/BTC-USD").body().get("bids").size());
    }

    private HttpResult get(String path) throws Exception {
        return send("GET", path, null);
    }

    private HttpResult post(String json) throws Exception {
        return send("POST", "/api/v1/orders", json);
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
        return new HttpResult(response.statusCode(), body);
    }

    private static String order(
            String side,
            String price,
            long quantity,
            String clientOrderId,
            String account,
            String prevention
    ) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", "BTC-USD");
        node.put("side", side);
        node.put("type", "LIMIT");
        node.put("timeInForce", "GTC");
        node.put("price", price);
        node.put("quantity", quantity);
        node.put("clientOrderId", clientOrderId);
        node.put("accountId", account);
        if (prevention != null) {
            node.put("prevention", prevention);
        }
        return node.toString();
    }

    private static String fok(String side, String price, long quantity, String account, String prevention) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", "BTC-USD");
        node.put("side", side);
        node.put("type", "LIMIT");
        node.put("timeInForce", "FOK");
        node.put("price", price);
        node.put("quantity", quantity);
        node.put("clientOrderId", "fok");
        node.put("accountId", account);
        node.put("prevention", prevention);
        return node.toString();
    }

    private record HttpResult(int status, JsonNode body) {
    }
}
