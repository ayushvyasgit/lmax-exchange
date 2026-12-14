package exchange.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeDurabilityHttpTest {
    @TempDir
    Path dir;

    private ExchangeRuntime runtime;
    private ExchangeHttpServer server;
    private final HttpClient client = HttpClient.newHttpClient();
    private String base;

    @AfterEach
    void tearDown() {
        if (runtime != null) {
            runtime.close();
        }
        if (server != null) {
            server.close();
        }
    }

    @Test
    void aMemoryProcessReportsThatTheLogIsNotDurable() throws Exception {
        server = ExchangeHttpServer.start(0);
        base = "http://127.0.0.1:" + server.port();
        long applied = get("/api/v1/ingress").body().get("applied").asLong();
        HttpResult status = get("/api/v1/durability");
        assertEquals(200, status.status());
        assertEquals("*", status.accessControl());
        assertFalse(status.body().get("enabled").asBoolean());
        assertEquals(0, status.body().get("appended").asInt());
        assertEquals(0, status.body().get("entries").size());
        assertNull(status.body().get("fault").textValue());
        assertEquals(405, send("POST", "/api/v1/durability", "{}").status());
        assertEquals(applied, get("/api/v1/ingress").body().get("applied").asLong());
    }

    @Test
    void aRestartServesTheSameBookFromTheFile() throws Exception {
        runtime = ExchangeRuntime.start(0, 0, dir);
        base = "http://127.0.0.1:" + runtime.httpPort();
        HttpResult rested = post("/api/v1/orders", order("BTC-USD", "SELL", "100.00", 2, "maker", "DESK"));
        assertEquals(201, rested.status());
        HttpResult taken = post("/api/v1/orders", order("BTC-USD", "BUY", "100.00", 1, "taker", "TAKER"));
        assertEquals(201, taken.status());
        long applied = get("/api/v1/ingress").body().get("applied").asLong();

        HttpResult status = get("/api/v1/durability");
        assertEquals(200, status.status());
        assertTrue(status.body().get("enabled").asBoolean());
        assertEquals(2, status.body().get("appended").asInt());
        assertEquals(1, status.body().get("firstIndex").asInt());
        assertEquals(0, status.body().get("dropped").asInt());
        assertTrue(status.body().get("bytes").asLong() > 0);
        assertEquals(8, status.body().get("chain").asText().length());
        assertEquals(2, status.body().get("entries").size());
        assertTrue(status.body().get("entries").get(0).get("line").asText().startsWith("ENTER "));
        assertEquals(applied, get("/api/v1/ingress").body().get("applied").asLong());

        HttpResult shot = post("/api/v1/snapshots", "");
        assertEquals(201, shot.status());
        assertEquals(1, get("/api/v1/durability").body().get("snapshots").asInt());
        assertEquals(shot.body().get("id").asInt(), get("/api/v1/durability").body().get("newestSnapshotId").asInt());
        runtime.close();
        runtime = null;

        runtime = ExchangeRuntime.start(0, 0, dir);
        base = "http://127.0.0.1:" + runtime.httpPort();
        HttpResult recovered = get("/api/v1/durability");
        assertTrue(recovered.body().get("genesis").asBoolean() || recovered.body().get("recoverySnapshotId").asInt() > 0);
        assertEquals(2, recovered.body().get("appended").asInt());
        assertEquals(shot.body().get("id").asInt(), recovered.body().get("recoverySnapshotId").asInt());
        assertTrue(recovered.body().get("suffixApplied").asInt() >= 0);
        HttpResult orders = get("/api/v1/orders?symbol=BTC-USD&working=true");
        assertEquals(200, orders.status());
        assertEquals(1, orders.body().get("orders").size());
        assertEquals("SELL", orders.body().get("orders").get(0).get("side").asText());
        assertEquals(1, orders.body().get("orders").get(0).get("leavesQuantity").asInt());

        HttpResult again = post("/api/v1/orders", order("BTC-USD", "BUY", "99.00", 1, "again", "DESK"));
        assertEquals(201, again.status());
        assertEquals(3, again.body().get("order").get("id").asInt());
        assertEquals(3, get("/api/v1/durability").body().get("appended").asInt());
    }

    @Test
    void theJournalDirectoryDefaultsToDataAndCanBeTurnedOff() {
        assertEquals(Path.of("data", "exchange"), ExchangeApplication.resolveJournalDir(new String[0], null));
        assertEquals(Path.of("custom", "log"), ExchangeApplication.resolveJournalDir(new String[]{"--journal-dir", "custom/log"}, "data/exchange"));
        assertEquals(null, ExchangeApplication.resolveJournalDir(new String[]{"--port", "9"}, "off"));
        assertEquals(null, ExchangeApplication.resolveJournalDir(new String[]{"--journal-dir", "-"}, null));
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
