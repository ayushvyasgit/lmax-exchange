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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeSnapshotHttpTest {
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
    void anEmptyBookCanBeSnapshottedAndTheCatalogDoesNotEnterTheRing() throws Exception {
        long applied = get("/api/v1/ingress").body().get("applied").asLong();
        HttpResult catalog = get("/api/v1/snapshots");
        assertEquals(200, catalog.status());
        assertEquals("*", catalog.accessControl());
        assertEquals(8, catalog.body().get("capacity").asInt());
        assertEquals(0, catalog.body().get("taken").asInt());
        assertEquals(0, catalog.body().get("entries").size());
        assertEquals(applied, get("/api/v1/ingress").body().get("applied").asLong());

        HttpResult taken = post("/api/v1/snapshots", "");
        assertEquals(201, taken.status());
        assertEquals(1, taken.body().get("id").asInt());
        assertEquals(0, taken.body().get("journalIndex").asInt());
        assertEquals("00000000", taken.body().get("chain").asText());
        assertEquals(0, taken.body().get("orderCount").asInt());
        assertEquals(0, taken.body().get("orders").size());
        assertEquals(applied + 1, get("/api/v1/ingress").body().get("applied").asLong());

        HttpResult listed = get("/api/v1/snapshots");
        assertEquals(1, listed.body().get("taken").asInt());
        assertEquals(1, listed.body().get("entries").get(0).get("id").asInt());
        assertEquals(applied + 1, get("/api/v1/ingress").body().get("applied").asLong());

        HttpResult check = get("/api/v1/snapshots/1/check");
        assertEquals(200, check.status());
        assertTrue(check.body().get("agrees").asBoolean());
        assertTrue(check.body().get("anchored").asBoolean());
        assertTrue(check.body().get("prefixChecked").asBoolean());
        assertEquals(0, check.body().get("suffixApplied").asInt());
        assertEquals(0, check.body().get("mismatches").size());
        assertEquals(applied + 2, get("/api/v1/ingress").body().get("applied").asLong());
        long afterCheck = get("/api/v1/ingress").body().get("applied").asLong();

        assertEquals(404, get("/api/v1/snapshots/9").status());
        assertEquals("UNKNOWN_SNAPSHOT", get("/api/v1/snapshots/9").body().get("code").asText());
        assertEquals(404, get("/api/v1/snapshots/9/check").status());
        assertEquals(400, get("/api/v1/snapshots/0").status());
        assertEquals(400, get("/api/v1/snapshots/nope").status());
        assertEquals(404, get("/api/v1/snapshots/1/extra").status());
        assertEquals(405, send("DELETE", "/api/v1/snapshots", null).status());
        assertEquals(405, send("POST", "/api/v1/snapshots/1/check", "{}").status());
        assertEquals(afterCheck, get("/api/v1/ingress").body().get("applied").asLong());
    }

    @Test
    void aTradeIsInTheImageAndTheNextCommandStillAgrees() throws Exception {
        HttpResult rested = post("/api/v1/orders", order("BTC-USD", "SELL", "100.50", 4, "maker", "DESK"));
        assertEquals(201, rested.status());
        HttpResult taken = post("/api/v1/orders", order("BTC-USD", "BUY", "100.50", 4, "taker", "TAKER"));
        assertEquals(201, taken.status());

        HttpResult shot = post("/api/v1/snapshots", "");
        assertEquals(201, shot.status());
        assertEquals(2, shot.body().get("journalIndex").asInt());
        assertEquals(8, shot.body().get("chain").asText().length());
        assertEquals(2, shot.body().get("orderCount").asInt());
        assertEquals(0, shot.body().get("working").asInt());
        assertEquals(2, shot.body().get("positionCount").asInt());
        assertEquals(1, shot.body().get("tradeCount").asInt());
        assertEquals("FILLED", shot.body().get("orders").get(0).get("status").asText());
        assertEquals("100.50", shot.body().get("orders").get(0).get("price").asText());
        assertEquals("DESK", shot.body().get("positions").get(0).get("accountId").asText());
        assertEquals(-4, shot.body().get("positions").get(0).get("netQuantity").asInt());
        assertEquals("SHORT", shot.body().get("positions").get(0).get("exposure").asText());
        assertEquals("TAKER", shot.body().get("positions").get(1).get("accountId").asText());
        assertEquals(4, shot.body().get("positions").get(1).get("netQuantity").asInt());
        assertEquals("100.50", shot.body().get("positions").get(1).get("markPrice").asText());
        JsonNode book = shot.body().get("books").get(0);
        assertEquals("BTC-USD", book.get("symbol").asText());
        assertEquals(0, book.get("resting").size());
        assertEquals(1, book.get("trades").size());
        assertEquals("100.50", book.get("trades").get(0).get("price").asText());
        assertTrue(get("/api/v1/snapshots/1/check").body().get("agrees").asBoolean());

        HttpResult later = post("/api/v1/orders", order("ETH-USD", "BUY", "3500.00", 2, "ether", "DESK"));
        assertEquals(201, later.status());
        HttpResult second = post("/api/v1/snapshots", "");
        assertEquals(201, second.status());
        assertEquals(2, second.body().get("id").asInt());
        assertEquals(3, second.body().get("journalIndex").asInt());
        assertEquals("ETH-USD", second.body().get("books").get(1).get("symbol").asText());
        assertEquals(1, second.body().get("books").get(1).get("resting").size());

        HttpResult catalog = get("/api/v1/snapshots");
        assertEquals(2, catalog.body().get("taken").asInt());
        assertEquals(2, catalog.body().get("retained").asInt());
        assertEquals(0, catalog.body().get("dropped").asInt());
        assertEquals(2, catalog.body().get("entries").get(0).get("id").asInt());
        assertEquals(1, catalog.body().get("entries").get(1).get("id").asInt());
        assertFalse(catalog.body().get("entries").get(0).has("orders"));

        JsonNode recovered = get("/api/v1/snapshots/1/check").body();
        assertTrue(recovered.get("agrees").asBoolean());
        assertTrue(recovered.get("prefixChecked").asBoolean());
        assertEquals(1, recovered.get("suffixApplied").asInt());
        assertEquals(1, recovered.get("suffixMatched").asInt());
        assertEquals(3, recovered.get("liveAppended").asInt());
        assertEquals(0, recovered.get("mismatches").size());
        assertTrue(get("/api/v1/snapshots/2/check").body().get("agrees").asBoolean());

        HttpResult detail = get("/api/v1/snapshots/1");
        assertEquals(200, detail.status());
        assertEquals(2, detail.body().get("journalIndex").asInt());
        assertEquals(2, detail.body().get("orders").size());
    }

    private HttpResult get(String path) throws Exception {
        return send("GET", path, null);
    }

    private HttpResult post(String path, String json) throws Exception {
        return send("POST", path, json);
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

    private static String order(
            String symbol,
            String side,
            String price,
            long quantity,
            String clientOrderId,
            String accountId
    ) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", symbol);
        node.put("side", side);
        node.put("type", "LIMIT");
        node.put("timeInForce", "GTC");
        node.put("price", price);
        node.put("quantity", quantity);
        node.put("clientOrderId", clientOrderId);
        node.put("accountId", accountId);
        return node.toString();
    }

    private record HttpResult(int status, JsonNode body, String accessControl) {
    }
}
