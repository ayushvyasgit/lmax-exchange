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
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ExchangeLatencyHttpTest {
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
    void aProbeIsServedWithoutEnteringTheLiveRing() throws Exception {
        HttpResult before = get("/api/v1/latency");
        assertEquals(200, before.status());
        assertEquals("*", before.accessControl());
        assertFalse(before.body().get("ran").asBoolean());
        assertFalse(before.body().get("running").asBoolean());
        assertEquals(0, before.body().get("paths").size());
        long applied = get("/api/v1/ingress").body().get("applied").asLong();
        assertEquals(applied, get("/api/v1/ingress").body().get("applied").asLong());

        HttpResult rested = post("/api/v1/orders", order("ETH-USD", "BUY", "3500.00", 2, "kept", "DESK"));
        assertEquals(201, rested.status());
        long orderId = rested.body().get("order").get("id").asLong();
        long afterOrder = get("/api/v1/ingress").body().get("applied").asLong();
        long appended = get("/api/v1/journal").body().get("appended").asLong();
        assertTrue(afterOrder > applied);
        assertEquals(1, appended);

        assertEquals(400, post("/api/v1/latency", "{\"iterations\":0}").status());
        assertEquals("BAD_REQUEST", post("/api/v1/latency", "{\"iterations\":0}").body().get("code").asText());
        assertEquals(400, post("/api/v1/latency", "{\"warmup\":-1,\"iterations\":1}").status());
        assertEquals(400, post("/api/v1/latency", "{\"iterations\":" + 5_000 + "}").status());
        assertEquals(400, post("/api/v1/latency", "{").status());
        HttpResult unknown = post("/api/v1/latency", "{\"iterations\":1,\"warmup\":0,\"symbol\":\"DOGE-USD\"}");
        assertEquals(404, unknown.status());
        assertEquals("UNKNOWN_INSTRUMENT", unknown.body().get("code").asText());
        assertEquals(405, send("DELETE", "/api/v1/latency", null).status());
        assertEquals(afterOrder, get("/api/v1/ingress").body().get("applied").asLong());

        HttpResult accepted = post("/api/v1/latency", "{\"iterations\":12,\"warmup\":2,\"symbol\":\"btc-usd\"}");
        assertEquals(202, accepted.status());
        assertEquals("*", accepted.accessControl());
        JsonNode report = awaitReport();
        assertTrue(report.get("ran").asBoolean());
        assertFalse(report.get("running").asBoolean());
        assertTrue(report.get("ok").asBoolean(), report.get("fault").toString());
        assertEquals("BTC-USD", report.get("symbol").asText());
        assertEquals(2, report.get("warmup").asInt());
        assertEquals(12, report.get("iterations").asInt());
        assertTrue(report.get("measuredAtMillis").asLong() > 0);
        assertTrue(report.get("totalElapsedNanos").asLong() > 0);
        assertEquals(5, report.get("paths").size());
        assertPath(report, 0, "MATCH", 12, 12);
        assertPath(report, 1, "READ", 0, 12);
        assertPath(report, 2, "REST", 0, 12);
        assertPath(report, 3, "TAKE", 12, 12);
        assertPath(report, 4, "CANCEL", 0, 12);

        assertEquals(afterOrder, get("/api/v1/ingress").body().get("applied").asLong());
        assertEquals(appended, get("/api/v1/journal").body().get("appended").asLong());
        HttpResult still = get("/api/v1/orders/" + orderId);
        assertEquals(200, still.status());
        assertEquals("NEW", still.body().get("status").asText());
        assertEquals("ETH-USD", still.body().get("symbol").asText());

        long measuredAt = report.get("measuredAtMillis").asLong();
        long afterRead = get("/api/v1/ingress").body().get("applied").asLong();
        HttpResult again = get("/api/v1/latency");
        assertEquals(measuredAt, again.body().get("measuredAtMillis").asLong());
        assertEquals(afterRead, get("/api/v1/ingress").body().get("applied").asLong());
    }

    private static void assertPath(JsonNode report, int index, String kind, int fills, int samples) {
        JsonNode path = report.get("paths").get(index);
        assertEquals(kind, path.get("kind").asText());
        assertEquals(samples, path.get("samples").asInt());
        assertEquals(fills, path.get("fills").asInt());
        assertEquals(0, path.get("failures").asInt());
        assertTrue(path.get("ok").asBoolean());
        assertTrue(path.get("fault").isNull());
        assertTrue(path.get("elapsedNanos").asLong() > 0);
        assertTrue(path.get("throughput").asLong() > 0);
        assertTrue(path.get("minNanos").asLong() <= path.get("p50Nanos").asLong());
        assertTrue(path.get("p50Nanos").asLong() <= path.get("p90Nanos").asLong());
        assertTrue(path.get("p90Nanos").asLong() <= path.get("p99Nanos").asLong());
        assertTrue(path.get("p99Nanos").asLong() <= path.get("p999Nanos").asLong());
        assertTrue(path.get("p999Nanos").asLong() <= path.get("maxNanos").asLong());
        assertTrue(path.get("meanNanos").asLong() >= path.get("minNanos").asLong());
        assertTrue(path.get("meanNanos").asLong() <= path.get("maxNanos").asLong());
        assertTrue(path.get("buckets").size() > 0);
        long counted = 0;
        for (JsonNode bucket : path.get("buckets")) {
            counted += bucket.get("count").asLong();
            assertTrue(bucket.get("upperNanos").asLong() > bucket.get("lowerNanos").asLong());
        }
        assertEquals(samples, counted);
    }

    private JsonNode awaitReport() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        JsonNode last = null;
        while (System.nanoTime() < deadline) {
            HttpResult got = get("/api/v1/latency");
            assertEquals(200, got.status());
            last = got.body();
            if (last.get("ran").asBoolean() && !last.get("running").asBoolean()) {
                return last;
            }
            Thread.sleep(15);
        }
        fail("probe did not finish: " + last);
        return last;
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
        private HttpResult {
            assertNotNull(body);
        }
    }
}
