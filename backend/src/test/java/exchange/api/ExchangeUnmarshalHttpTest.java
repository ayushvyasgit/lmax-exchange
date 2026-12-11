package exchange.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import exchange.domain.NewOrder;
import exchange.domain.Side;
import exchange.engine.EngineGateway;
import exchange.engine.MatchingEngine;
import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.replicate.Replicator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeUnmarshalHttpTest {
    private ExchangeHttpServer server;
    private EngineGateway gateway;
    private final HttpClient client = HttpClient.newHttpClient();

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.close();
        }
        if (gateway != null) {
            gateway.close();
        }
    }

    @Test
    void anEmptyCursorHasNoCommand() throws Exception {
        server = ExchangeHttpServer.start(0);
        HttpResult cursor = get("/api/v1/unmarshal");
        assertEquals(200, cursor.status());
        assertEquals("*", cursor.accessControl());
        assertEquals(0, cursor.body().get("decoded").asInt());
        assertEquals(0, cursor.body().get("rejected").asInt());
        assertEquals(0, cursor.body().get("malformed").asInt());
        assertEquals(0, cursor.body().get("lastRejectIndex").asInt());
        assertTrue(cursor.body().get("lastReject").isNull());
        assertTrue(cursor.body().get("lastRejectDetail").isNull());
        assertTrue(cursor.body().get("command").isNull());
        assertEquals(405, send("POST", "/api/v1/unmarshal", "{}").status());
        assertEquals(405, send("DELETE", "/api/v1/unmarshal", null).status());
    }

    @Test
    void aTradeShowsTheDecodedCommandAndTheReadDoesNotEnterTheRing() throws Exception {
        server = ExchangeHttpServer.start(0);
        assertEquals(201, post("/api/v1/orders", order("BTC-USD", "SELL", "100.50", 4, "maker")).status());
        HttpResult taken = post("/api/v1/orders", order("BTC-USD", "BUY", "100.50", 3, "taker"));
        assertEquals(201, taken.status());

        HttpResult ingress = get("/api/v1/ingress");
        long processed = ingress.body().get("processed").asLong();
        for (int i = 0; i < 5; i++) {
            assertEquals(200, get("/api/v1/unmarshal").status());
        }
        assertEquals(processed, get("/api/v1/ingress").body().get("processed").asLong());

        JsonNode body = get("/api/v1/unmarshal").body();
        assertEquals(2, body.get("decoded").asInt());
        assertEquals(0, body.get("rejected").asInt());
        assertEquals(0, body.get("malformed").asInt());
        assertTrue(body.get("lastReject").isNull());
        JsonNode command = body.get("command");
        assertEquals(2, command.get("index").asInt());
        assertEquals("ENTER", command.get("kind").asText());
        assertEquals("BTC-USD", command.get("symbol").asText());
        assertEquals("BUY", command.get("side").asText());
        assertEquals("LIMIT", command.get("type").asText());
        assertEquals("GTC", command.get("timeInForce").asText());
        assertEquals("100.50", command.get("price").asText());
        assertEquals(10_050, command.get("priceTicks").asInt());
        assertEquals(3, command.get("quantity").asInt());
        assertEquals("taker", command.get("clientOrderId").asText());
        assertEquals("DESK", command.get("accountId").asText());
        assertTrue(command.get("cancelOrderId").isNull());
        assertTrue(command.get("line").asText().startsWith("ENTER "));
        assertTrue(command.get("line").asText().contains("taker"));

        JsonNode journal = get("/api/v1/journal?limit=8").body();
        assertEquals(journal.get("entries").get(0).get("line").asText(), command.get("line").asText());
        assertEquals(journal.get("entries").get(0).get("index").asInt(), command.get("index").asInt());

        HttpResult resting = post("/api/v1/orders", order("BTC-USD", "BUY", "90.00", 1, "rest"));
        assertEquals(201, resting.status());
        assertEquals(200, send("DELETE", "/api/v1/orders/" + resting.body().get("order").get("id").asLong(), null).status());
        JsonNode cancel = get("/api/v1/unmarshal").body();
        assertEquals(4, cancel.get("decoded").asInt());
        assertEquals("CANCEL", cancel.get("command").get("kind").asText());
        assertEquals(resting.body().get("order").get("id").asLong(), cancel.get("command").get("cancelOrderId").asLong());
        assertTrue(cancel.get("command").get("symbol").isNull());
        assertTrue(cancel.get("command").get("price").isNull());
        assertTrue(cancel.get("command").get("quantity").isNull());
        assertTrue(cancel.get("command").get("line").asText().startsWith("CANCEL "));
        assertEquals(
                get("/api/v1/journal?limit=1").body().get("entries").get(0).get("line").asText(),
                cancel.get("command").get("line").asText()
        );
        assertTrue(get("/api/v1/journal/replay").body().get("chainValid").asBoolean());
        assertEquals(4, get("/api/v1/journal/replay").body().get("matched").asInt());
    }

    @Test
    void aMarketOrderOmitsThePrice() throws Exception {
        server = ExchangeHttpServer.start(0);
        assertEquals(201, post("/api/v1/orders", order("ETH-USD", "SELL", "3500.00", 1, "maker")).status());
        ObjectNode market = Json.mapper().createObjectNode();
        market.put("symbol", "ETH-USD");
        market.put("side", "BUY");
        market.put("type", "MARKET");
        market.put("timeInForce", "IOC");
        market.put("quantity", 1);
        assertEquals(201, post("/api/v1/orders", market.toString()).status());
        JsonNode command = get("/api/v1/unmarshal").body().get("command");
        assertEquals("MARKET", command.get("type").asText());
        assertEquals("IOC", command.get("timeInForce").asText());
        assertEquals("ETH-USD", command.get("symbol").asText());
        assertTrue(command.get("price").isNull());
        assertTrue(command.get("priceTicks").isNull());
        assertTrue(command.get("clientOrderId").isNull());
        assertTrue(command.get("accountId").isNull());
    }

    @Test
    void aMismatchReturns409AndTheNextOrderIsIndexOne() throws Exception {
        AtomicInteger enters = new AtomicInteger();
        IngressHandler rewrite = (event, sequence) -> {
            if (event.kind() == IngressEvent.Kind.ENTER && enters.getAndIncrement() == 0) {
                NewOrder claim = event.order();
                event.enter(new NewOrder(
                        claim.symbol(),
                        Side.SELL,
                        claim.type(),
                        claim.timeInForce(),
                        claim.priceTicks(),
                        claim.quantity(),
                        claim.clientOrderId(),
                        claim.accountId()
                ));
            }
        };
        gateway = new EngineGateway(MatchingEngine.withDefaults(), 32, List.of(), List.of(rewrite), Replicator.create());
        server = ExchangeHttpServer.startShared(0, gateway);

        HttpResult rejected = post("/api/v1/orders", order("BTC-USD", "BUY", "100.00", 1, "mine"));
        assertEquals(409, rejected.status());
        assertEquals("SIDE", rejected.body().get("code").asText());
        assertEquals("side BUY does not match the command SELL", rejected.body().get("message").asText());
        assertEquals(0, get("/api/v1/books/BTC-USD").body().get("bids").size());
        assertEquals(0, get("/api/v1/journal").body().get("appended").asInt());
        JsonNode cursor = get("/api/v1/unmarshal").body();
        assertEquals(0, cursor.get("decoded").asInt());
        assertEquals(1, cursor.get("rejected").asInt());
        assertEquals(0, cursor.get("malformed").asInt());
        assertEquals("SIDE", cursor.get("lastReject").asText());
        assertEquals(1, cursor.get("lastRejectIndex").asInt());
        assertTrue(cursor.get("command").isNull());
        assertEquals(0, get("/api/v1/replication").body().get("confirmedIndex").asInt());
        assertTrue(get("/api/v1/replication").body().get("inStep").asBoolean());

        HttpResult accepted = post("/api/v1/orders", order("BTC-USD", "BUY", "100.00", 1, "good"));
        assertEquals(201, accepted.status());
        assertEquals(1, accepted.body().get("order").get("id").asInt());
        JsonNode recovered = get("/api/v1/unmarshal").body();
        assertEquals(1, recovered.get("decoded").asInt());
        assertEquals(1, recovered.get("rejected").asInt());
        assertEquals("SIDE", recovered.get("lastReject").asText());
        assertEquals("good", recovered.get("command").get("clientOrderId").asText());
        assertEquals("100.00", recovered.get("command").get("price").asText());
        assertEquals(1, recovered.get("command").get("index").asInt());
        assertEquals(1, get("/api/v1/journal").body().get("appended").asInt());
        assertEquals(1, get("/api/v1/replication").body().get("confirmedIndex").asInt());
        assertTrue(get("/api/v1/journal/replay").body().get("chainValid").asBoolean());
        assertEquals(1, get("/api/v1/journal/replay").body().get("matched").asInt());
    }

    private HttpResult get(String path) throws Exception {
        return send("GET", path, null);
    }

    private HttpResult post(String path, String json) throws Exception {
        return send("POST", path, json);
    }

    private HttpResult send(String method, String path, String json) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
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

    private static String order(String symbol, String side, String price, long quantity, String clientOrderId) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", symbol);
        node.put("side", side);
        node.put("type", "LIMIT");
        node.put("timeInForce", "GTC");
        node.put("price", price);
        node.put("quantity", quantity);
        node.put("clientOrderId", clientOrderId);
        node.put("accountId", "DESK");
        return node.toString();
    }

    private record HttpResult(int status, JsonNode body, String accessControl) {
    }
}
