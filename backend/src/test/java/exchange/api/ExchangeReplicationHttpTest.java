package exchange.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import exchange.engine.EngineGateway;
import exchange.engine.MatchingEngine;
import exchange.replicate.ReplicaRejectException;
import exchange.replicate.ReplicaReject;
import exchange.replicate.Replicator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeReplicationHttpTest {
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
    void anEmptyReplicaIsInStepWithTheJournal() throws Exception {
        server = ExchangeHttpServer.start(0);
        HttpResult replica = get("/api/v1/replication");
        assertEquals(200, replica.status());
        assertEquals("*", replica.accessControl());
        assertTrue(replica.body().get("running").asBoolean());
        assertEquals(0, replica.body().get("confirmedIndex").asInt());
        assertEquals(0, replica.body().get("primaryAppended").asInt());
        assertEquals(0, replica.body().get("lag").asInt());
        assertEquals(0, replica.body().get("pending").asInt());
        assertEquals(0, replica.body().get("rejected").asInt());
        assertEquals(0, replica.body().get("abandoned").asInt());
        assertEquals("00000000", replica.body().get("confirmedChain").asText());
        assertEquals("00000000", replica.body().get("primaryChain").asText());
        assertTrue(replica.body().get("inStep").asBoolean());
        assertTrue(replica.body().get("chainsEqual").asBoolean());
        assertTrue(replica.body().get("prefixMatches").asBoolean());
        assertTrue(replica.body().get("chainValid").asBoolean());
        assertTrue(replica.body().get("lastReject").isNull());
        assertEquals(0, replica.body().get("entries").size());
        assertTrue(replica.body().get("capacity").asInt() >= 1);
        assertEquals(405, send("POST", "/api/v1/replication", "{}").status());
        assertEquals(400, get("/api/v1/replication?limit=0").status());
        assertEquals(400, get("/api/v1/replication?limit=41").status());
        assertEquals(400, get("/api/v1/replication?limit=nope").status());
    }

    @Test
    void aTradeIsConfirmedOnTheReplicaAndTheReadDoesNotEnterTheRing() throws Exception {
        server = ExchangeHttpServer.start(0);
        assertEquals(201, post("/api/v1/orders", order("BTC-USD", "SELL", "100.50", 4, "maker")).status());
        HttpResult taken = post("/api/v1/orders", order("BTC-USD", "BUY", "100.50", 4, "taker"));
        assertEquals(201, taken.status());

        HttpResult ingress = get("/api/v1/ingress");
        long processed = ingress.body().get("processed").asLong();
        for (int i = 0; i < 5; i++) {
            assertEquals(200, get("/api/v1/replication").status());
        }
        assertEquals(processed, get("/api/v1/ingress").body().get("processed").asLong());

        HttpResult replica = get("/api/v1/replication?limit=8");
        JsonNode body = replica.body();
        assertEquals(2, body.get("confirmedIndex").asInt());
        assertEquals(2, body.get("primaryAppended").asInt());
        assertEquals(0, body.get("lag").asInt());
        assertTrue(body.get("inStep").asBoolean());
        assertTrue(body.get("chainsEqual").asBoolean());
        assertTrue(body.get("prefixMatches").asBoolean());
        assertTrue(body.get("bytes").asLong() > 0);
        assertEquals(2, body.get("entries").size());
        JsonNode newest = body.get("entries").get(0);
        assertEquals(2, newest.get("index").asInt());
        assertEquals(8, newest.get("checksum").asText().length());
        assertTrue(newest.get("line").asText().startsWith("ENTER "));
        assertTrue(newest.get("bytes").asInt() >= newest.get("line").asText().length());

        JsonNode journal = get("/api/v1/journal?limit=8").body();
        assertEquals(journal.get("chain").asText(), body.get("confirmedChain").asText());
        assertEquals(journal.get("chain").asText(), body.get("primaryChain").asText());
        assertEquals(journal.get("entries").get(0).get("line").asText(), newest.get("line").asText());
        assertEquals(journal.get("entries").get(0).get("checksum").asText(), newest.get("checksum").asText());
        assertEquals(journal.get("entries").get(1).get("line").asText(), body.get("entries").get(1).get("line").asText());

        HttpResult one = get("/api/v1/replication?limit=1");
        assertEquals(1, one.body().get("entries").size());
        assertEquals(2, one.body().get("entries").get(0).get("index").asInt());
        assertEquals(2, one.body().get("confirmedIndex").asInt());
        assertTrue(get("/api/v1/journal/replay").body().get("chainValid").asBoolean());
        assertEquals(2, get("/api/v1/journal/replay").body().get("matched").asInt());
    }

    @Test
    void aRefusedCopyReturns503AndTheNextCommandIsIndexOne() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Replicator replicator = Replicator.create(frame -> {
            if (calls.getAndIncrement() == 0) {
                throw new ReplicaRejectException(ReplicaReject.CHECKSUM, "copy disagreed");
            }
        });
        gateway = new EngineGateway(MatchingEngine.withDefaults(), 32, java.util.List.of(), replicator);
        server = ExchangeHttpServer.startShared(0, gateway);

        HttpResult refused = post("/api/v1/orders", order("BTC-USD", "BUY", "100.00", 1, "bad"));
        assertEquals(503, refused.status());
        assertEquals("CHECKSUM", refused.body().get("code").asText());
        assertTrue(refused.body().get("message").asText().contains("copy disagreed"));
        assertEquals(0, get("/api/v1/journal").body().get("appended").asInt());
        assertEquals(0, get("/api/v1/books/BTC-USD").body().get("bids").size());
        JsonNode replica = get("/api/v1/replication").body();
        assertEquals(0, replica.get("confirmedIndex").asInt());
        assertEquals(1, replica.get("rejected").asInt());
        assertEquals(1, replica.get("abandoned").asInt());
        assertEquals("CHECKSUM", replica.get("lastReject").asText());
        assertTrue(replica.get("lastRejectDetail").asText().contains("copy disagreed"));
        assertEquals(1, replica.get("lastRejectIndex").asInt());
        assertTrue(replica.get("inStep").asBoolean());
        assertEquals(0, replica.get("entries").size());

        HttpResult accepted = post("/api/v1/orders", order("BTC-USD", "BUY", "100.00", 1, "good"));
        assertEquals(201, accepted.status());
        assertEquals(1, accepted.body().get("order").get("id").asInt());
        JsonNode recovered = get("/api/v1/replication").body();
        assertEquals(1, recovered.get("confirmedIndex").asInt());
        assertEquals(1, recovered.get("rejected").asInt());
        assertEquals(1, recovered.get("abandoned").asInt());
        assertTrue(recovered.get("inStep").asBoolean());
        assertTrue(recovered.get("chainsEqual").asBoolean());
        assertEquals(1, recovered.get("entries").size());
        assertTrue(recovered.get("entries").get(0).get("line").asText().contains("good"));
        assertEquals(1, get("/api/v1/journal").body().get("appended").asInt());
        assertEquals(1, get("/api/v1/books/BTC-USD").body().get("bids").size());
        JsonNode replay = get("/api/v1/journal/replay").body();
        assertTrue(replay.get("chainValid").asBoolean());
        assertEquals(1, replay.get("matched").asInt());
        assertEquals(0, replay.get("mismatches").size());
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
