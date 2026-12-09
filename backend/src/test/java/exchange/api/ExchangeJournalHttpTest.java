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

class ExchangeJournalHttpTest {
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
    void anEmptyJournalReplaysClean() throws Exception {
        HttpResult journal = get("/api/v1/journal");
        assertEquals(200, journal.status());
        assertEquals("*", journal.accessControl());
        assertEquals(0, journal.body().get("appended").asInt());
        assertEquals(0, journal.body().get("dropped").asInt());
        assertEquals(0, journal.body().get("pending").asInt());
        assertEquals("00000000", journal.body().get("chain").asText());
        assertEquals(0, journal.body().get("entries").size());
        assertTrue(journal.body().get("capacity").asInt() >= 1);

        HttpResult replay = get("/api/v1/journal/replay");
        assertEquals(200, replay.status());
        assertTrue(replay.body().get("chainValid").asBoolean());
        assertTrue(replay.body().get("complete").asBoolean());
        assertEquals(0, replay.body().get("compared").asInt());
        assertEquals(0, replay.body().get("matched").asInt());
        assertEquals(0, replay.body().get("mismatches").size());
        assertEquals(405, send("POST", "/api/v1/journal", "{}").status());
        assertEquals(405, send("POST", "/api/v1/journal/replay", "{}").status());
        assertEquals(400, get("/api/v1/journal?limit=0").status());
        assertEquals(400, get("/api/v1/journal?limit=201").status());
        assertEquals(400, get("/api/v1/journal?limit=nope").status());
    }

    @Test
    void aTradeIsNewestFirstAndAReplayAgrees() throws Exception {
        HttpResult rested = post("/api/v1/orders", order("BTC-USD", "SELL", "LIMIT", "100.50", 4, "maker", "DESK"));
        assertEquals(201, rested.status());
        HttpResult taken = post("/api/v1/orders", order("BTC-USD", "BUY", "LIMIT", "100.50", 4, "taker", "TAKER"));
        assertEquals(201, taken.status());
        long tradeId = taken.body().get("trades").get(0).get("tradeId").asLong();

        HttpResult journal = get("/api/v1/journal?limit=10");
        assertEquals(2, journal.body().get("appended").asInt());
        assertEquals(2, journal.body().get("entries").size());
        JsonNode newest = journal.body().get("entries").get(0);
        assertEquals(2, newest.get("index").asInt());
        assertEquals("ENTER", newest.get("kind").asText());
        assertEquals("BUY", newest.get("side").asText());
        assertEquals("100.50", newest.get("price").asText());
        assertEquals("TAKER", newest.get("accountId").asText());
        assertEquals("taker", newest.get("clientOrderId").asText());
        assertEquals("FILLED", newest.get("status").asText());
        assertTrue(newest.get("sealed").asBoolean());
        assertTrue(newest.get("applied").asBoolean());
        assertEquals(tradeId, newest.get("tradeIds").get(0).asLong());
        assertEquals(8, newest.get("checksum").asText().length());
        assertTrue(newest.get("line").asText().startsWith("ENTER "));
        assertEquals(1, journal.body().get("entries").get(1).get("index").asInt());
        assertEquals("NEW", journal.body().get("entries").get(1).get("status").asText());

        HttpResult one = get("/api/v1/journal?limit=1");
        assertEquals(1, one.body().get("entries").size());
        assertEquals(2, one.body().get("entries").get(0).get("index").asInt());
        assertEquals(2, one.body().get("appended").asInt());

        HttpResult other = get("/api/v1/journal?symbol=eth-usd");
        assertEquals(0, other.body().get("entries").size());
        assertEquals(2, other.body().get("appended").asInt());
        HttpResult bitcoin = get("/api/v1/journal?symbol=btc-usd");
        assertEquals(2, bitcoin.body().get("entries").size());

        HttpResult replay = get("/api/v1/journal/replay");
        assertTrue(replay.body().get("chainValid").asBoolean());
        assertTrue(replay.body().get("complete").asBoolean());
        assertEquals(2, replay.body().get("matched").asInt());
        assertEquals(0, replay.body().get("mismatches").size());
        assertEquals(journal.body().get("chain").asText(), get("/api/v1/journal").body().get("chain").asText());
    }

    @Test
    void goldTicksCancelsAndFaultsStayInTheLog() throws Exception {
        HttpResult gold = post("/api/v1/orders", order("XAU-USD", "BUY", "LIMIT", "2650.10", 2, "gold", "DESK"));
        assertEquals(201, gold.status());
        long goldId = gold.body().get("order").get("id").asLong();
        HttpResult cancel = send("DELETE", "/api/v1/orders/" + goldId, null);
        assertEquals(200, cancel.status());
        HttpResult duplicate = post("/api/v1/orders", order("XAU-USD", "BUY", "LIMIT", "2650.10", 2, "gold", "DESK"));
        assertEquals(409, duplicate.status());
        HttpResult missing = send("DELETE", "/api/v1/orders/99", null);
        assertEquals(404, missing.status());

        HttpResult journal = get("/api/v1/journal?symbol=XAU-USD");
        assertEquals(4, journal.body().get("appended").asInt());
        JsonNode entries = journal.body().get("entries");
        assertEquals(3, entries.size());
        assertFalse(entries.get(0).get("applied").asBoolean());
        assertEquals("DUPLICATE_CLIENT_ORDER_ID", entries.get(0).get("fault").asText());
        assertEquals("CANCEL", entries.get(1).get("kind").asText());
        assertEquals(goldId, entries.get(1).get("cancelOrderId").asLong());
        assertEquals("XAU-USD", entries.get(1).get("symbol").asText());
        assertEquals("CANCELLED", entries.get(1).get("status").asText());
        assertEquals("2650.10", entries.get(2).get("price").asText());

        HttpResult all = get("/api/v1/journal");
        assertEquals(4, all.body().get("entries").size());
        assertEquals("UNKNOWN_ORDER", all.body().get("entries").get(0).get("fault").asText());
        assertTrue(all.body().get("entries").get(0).get("symbol").isNull());
        assertEquals("DUPLICATE_CLIENT_ORDER_ID", all.body().get("entries").get(1).get("fault").asText());
        assertFalse(all.body().get("entries").get(1).get("applied").asBoolean());
        JsonNode replay = get("/api/v1/journal/replay").body();
        assertTrue(replay.get("chainValid").asBoolean());
        assertTrue(replay.get("complete").asBoolean());
        assertEquals(4, replay.get("matched").asInt());
        assertEquals(0, replay.get("mismatches").size());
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
            String type,
            String price,
            long quantity,
            String clientOrderId,
            String accountId
    ) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", symbol);
        node.put("side", side);
        node.put("type", type);
        node.put("timeInForce", "GTC");
        if (price != null) {
            node.put("price", price);
        }
        node.put("quantity", quantity);
        node.put("clientOrderId", clientOrderId);
        node.put("accountId", accountId);
        return node.toString();
    }

    private record HttpResult(int status, JsonNode body, String accessControl) {
    }
}
