package exchange.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeOutputHttpTest {
    private ExchangeRuntime runtime;
    private final HttpClient client = HttpClient.newHttpClient();

    @AfterEach
    void tearDown() {
        if (runtime != null) {
            runtime.close();
        }
    }

    @Test
    void anIdleCursorIsEmptyAndTheReadDoesNotEnterTheRing() throws Exception {
        runtime = ExchangeRuntime.start(0, 0);
        HttpResult cursor = get("/api/v1/output");
        assertEquals(200, cursor.status());
        assertEquals("*", cursor.accessControl());
        assertEquals(0, cursor.body().get("markets").asInt());
        assertEquals(0, cursor.body().get("snapshots").asInt());
        assertEquals(0, cursor.body().get("unsubscribes").asInt());
        assertEquals(0, cursor.body().get("messages").asInt());
        assertEquals(0, cursor.body().get("faults").asInt());
        assertEquals("NONE", cursor.body().get("lastKind").asText());
        assertEquals("", cursor.body().get("lastSymbol").asText());
        assertTrue(cursor.body().get("running").asBoolean());
        assertEquals("blocking", cursor.body().get("waitStrategy").asText());
        assertEquals(cursor.body().get("capacity").asInt(), cursor.body().get("occupancy").asText().length());
        assertEquals(-1, cursor.body().get("claimCursor").asInt());

        long processed = get("/api/v1/ingress").body().get("processed").asLong();
        for (int attempt = 0; attempt < 5; attempt++) {
            assertEquals(200, get("/api/v1/output").status());
        }
        assertEquals(processed, get("/api/v1/ingress").body().get("processed").asLong());
        assertEquals(405, send("POST", "/api/v1/output", "{}").status());
        assertEquals(405, send("DELETE", "/api/v1/output", null).status());
    }

    @Test
    void aTradeMovesTheCursorAndNoSocketMeansNothingWasMarshalled() throws Exception {
        runtime = ExchangeRuntime.start(0, 0);
        assertEquals(201, post("/api/v1/orders", order("SELL", "maker")).status());
        assertEquals(201, post("/api/v1/orders", order("BUY", "taker")).status());

        long processed = get("/api/v1/ingress").body().get("processed").asLong();
        JsonNode body = awaitCaughtUp();
        assertEquals(processed, get("/api/v1/ingress").body().get("processed").asLong());
        assertTrue(body.get("markets").asLong() >= 2L);
        assertEquals(body.get("markets").asLong(), body.get("processed").asLong());
        assertEquals(0, body.get("snapshots").asInt());
        assertEquals(0, body.get("messages").asInt());
        assertEquals(0, body.get("faults").asInt());
        assertEquals("MARKET", body.get("lastKind").asText());
        assertEquals("BTC-USD", body.get("lastSymbol").asText());
        assertEquals(1, body.get("lastTrades").asInt());
        assertTrue(body.get("lastReports").asInt() >= 1);
        assertTrue(body.get("lastEngineSequence").asLong() > 0L);
        assertTrue(body.get("claimCursor").asLong() >= 1L);
        assertEquals(body.get("claimCursor").asLong(), body.get("publishedCursor").asLong());
        assertEquals(body.get("publishedCursor").asLong(), body.get("consumerSequence").asLong());
        assertEquals(0, body.get("behind").asInt());
        assertEquals(body.get("capacity").asInt(), body.get("free").asInt());
    }

    private JsonNode awaitCaughtUp() throws Exception {
        long deadline = System.nanoTime() + 2_000_000_000L;
        JsonNode body = null;
        while (System.nanoTime() < deadline) {
            body = get("/api/v1/output").body();
            if (body.get("markets").asLong() >= 2L && body.get("processed").asLong() >= body.get("markets").asLong()) {
                return body;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("output processor did not catch the book: " + body);
    }

    private HttpResult get(String path) throws Exception {
        return send("GET", path, null);
    }

    private HttpResult post(String path, String json) throws Exception {
        return send("POST", path, json);
    }

    private HttpResult send(String method, String path, String json) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + runtime.httpPort() + path));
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

    private static String order(String side, String clientOrderId) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", "BTC-USD");
        node.put("side", side);
        node.put("type", "LIMIT");
        node.put("timeInForce", "GTC");
        node.put("price", "100.00");
        node.put("quantity", 2);
        node.put("clientOrderId", clientOrderId);
        node.put("accountId", "SELL".equals(side) ? "DESK" : "TAKER");
        return node.toString();
    }

    private record HttpResult(int status, JsonNode body, String accessControl) {
    }
}
