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
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangePositionsHttpTest {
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
    void accountsAreDeskThenTakerAndAMissingAccountIsNotFound() throws Exception {
        JsonNode accounts = get("/api/v1/accounts").body();
        assertEquals(2, accounts.size());
        assertEquals("DESK", accounts.get(0).get("id").asText());
        assertEquals("Desk", accounts.get(0).get("name").asText());
        assertEquals("TAKER", accounts.get(1).get("id").asText());
        assertEquals(400, get("/api/v1/positions").status());
        assertEquals(404, get("/api/v1/positions?account=PROP").status());
        assertEquals(400, post("/api/v1/orders", order("BUY", "100.00", 1, "bad", "desk book")).status());
        assertEquals(405, post("/api/v1/accounts", "{}").status());
    }

    @Test
    void anOmittedAccountRestsOnTheDeskAndANamedAccountIsEchoed() throws Exception {
        JsonNode rested = post("/api/v1/orders", order("SELL", "100.00", 4, "maker", null)).body();
        assertEquals("DESK", rested.get("order").get("accountId").asText());
        assertEquals("DESK", rested.get("reports").get(0).get("accountId").asText());
        assertEquals("LIMIT", rested.get("reports").get(0).get("type").asText());
        assertEquals("100.00", rested.get("reports").get(0).get("price").asText());
        assertEquals(4, rested.get("reports").get(0).get("orderQuantity").asInt());

        JsonNode taken = post("/api/v1/orders", order("BUY", "100.00", 2, "taker", "taker")).body();
        assertEquals("TAKER", taken.get("order").get("accountId").asText());
        assertEquals("FILLED", taken.get("order").get("status").asText());

        JsonNode taker = position("TAKER");
        JsonNode desk = position("DESK");
        assertEquals("LONG", taker.get("exposure").asText());
        assertEquals(2, taker.get("netQuantity").asInt());
        assertEquals("100.00", taker.get("averagePrice").asText());
        assertEquals("200.00", taker.get("openCost").asText());
        assertEquals("0.00", taker.get("realizedPnl").asText());
        assertEquals("100.00", taker.get("markPrice").asText());
        assertEquals("0.00", taker.get("unrealizedPnl").asText());
        assertEquals("SHORT", desk.get("exposure").asText());
        assertEquals(-2, desk.get("netQuantity").asInt());
        assertEquals(1, get("/api/v1/orders?symbol=BTC-USD&working=true&account=DESK").body().get("orders").size());
        assertEquals(0, get("/api/v1/orders?symbol=BTC-USD&working=true&account=TAKER").body().get("orders").size());
    }

    @Test
    void theMarkMovesUnrealizedPnlAndARoundTripRealizesIt() throws Exception {
        JsonNode offer = post("/api/v1/orders", order("SELL", "100.00", 2, "offer", "DESK")).body();
        post("/api/v1/orders", order("BUY", "100.00", 1, "open", "TAKER"));
        post("/api/v1/orders", order("BUY", "98.00", 1, "bid", "DESK"));

        JsonNode open = position("TAKER");
        assertEquals(1, open.get("netQuantity").asInt());
        assertEquals("99.00", open.get("markPrice").asText());
        assertEquals("-1.00", open.get("unrealizedPnl").asText());
        assertEquals("BTC-USD", get("/api/v1/positions?account=TAKER&symbol=btc-usd").body().get("positions").get(0).get("symbol").asText());
        assertEquals(0, get("/api/v1/positions?account=TAKER&symbol=ETH-USD").body().get("positions").size());

        assertEquals(200, delete("/api/v1/orders/" + offer.get("order").get("id").asLong()).status());
        post("/api/v1/orders", order("BUY", "101.00", 1, "cover", "DESK"));
        post("/api/v1/orders", order("SELL", "101.00", 1, "exit", "TAKER"));

        JsonNode closed = position("TAKER");
        assertEquals("FLAT", closed.get("exposure").asText());
        assertTrue(closed.get("averagePrice").isNull());
        assertEquals("1.00", closed.get("realizedPnl").asText());
        assertEquals("0.00", closed.get("unrealizedPnl").asText());
        assertEquals("0.00", closed.get("openCost").asText());
        assertEquals("-1.00", position("DESK").get("realizedPnl").asText());
        assertEquals(0, position("DESK").get("netQuantity").asInt());
    }

    private JsonNode position(String account) throws Exception {
        JsonNode positions = get("/api/v1/positions?account=" + account).body().get("positions");
        assertEquals(1, positions.size());
        return positions.get(0);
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
        return new HttpResult(response.statusCode(), body);
    }

    private static String order(String side, String price, long quantity, String clientOrderId, String account) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", "BTC-USD");
        node.put("side", side);
        node.put("type", "LIMIT");
        node.put("timeInForce", "GTC");
        node.put("price", price);
        node.put("quantity", quantity);
        node.put("clientOrderId", clientOrderId);
        if (account != null) {
            node.put("accountId", account);
        }
        return node.toString();
    }

    private record HttpResult(int status, JsonNode body) {
    }
}
