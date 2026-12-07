package exchange.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketSocketTest {
    private final List<ExchangeRuntime> runtimes = new ArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void tearDown() {
        for (ExchangeRuntime runtime : runtimes) {
            runtime.close();
        }
    }

    @Test
    void aSubscriptionStreamsTheBookTheTapeAndTheTakerPosition() throws Exception {
        ExchangeRuntime runtime = start();
        SocketClient taker = SocketClient.open(runtime.wsPort());
        taker.send("{\"op\":\"subscribe\",\"symbol\":\"btc-usd\",\"account\":\"taker\",\"depth\":5,\"trades\":10}");

        JsonNode snapshot = taker.await("snapshot");
        assertEquals("BTC-USD", snapshot.get("symbol").asText());
        assertEquals("TAKER", snapshot.get("account").asText());
        assertEquals(0, snapshot.get("book").get("sequence").asInt());
        assertEquals(0, snapshot.get("trades").size());
        assertEquals(0, snapshot.get("orders").size());
        assertEquals(0, snapshot.get("positions").size());

        assertEquals(201, post(runtime, order("SELL", "100.00", 2, "maker", "DESK")));
        JsonNode rested = taker.await("book");
        assertEquals("100.00", rested.get("asks").get(0).get("price").asText());
        assertEquals(2, rested.get("asks").get(0).get("quantity").asInt());
        assertTrue(taker.quiet());

        assertEquals(201, post(runtime, order("BUY", "100.00", 2, "lift", "TAKER")));
        JsonNode book = taker.await("book");
        assertEquals(0, book.get("asks").size());
        JsonNode trade = taker.await("trade");
        assertEquals("100.00", trade.get("trade").get("price").asText());
        assertEquals("BUY", trade.get("trade").get("aggressorSide").asText());
        JsonNode created = taker.await("execution");
        assertEquals("NEW", created.get("report").get("execType").asText());
        assertEquals("TAKER", created.get("report").get("accountId").asText());
        JsonNode fill = taker.await("execution");
        assertEquals("TRADE", fill.get("report").get("execType").asText());
        assertEquals(2, fill.get("report").get("lastQuantity").asInt());
        JsonNode position = taker.await("position");
        assertEquals("LONG", position.get("position").get("exposure").asText());
        assertEquals(2, position.get("position").get("netQuantity").asInt());
        assertEquals("100.00", position.get("position").get("averagePrice").asText());
        assertEquals("0.00", position.get("position").get("realizedPnl").asText());
        assertTrue(taker.quiet());
    }

    @Test
    void theDeskHearsTheBookButNotTheTakerFillAndAnotherSymbolStillMovesAPosition() throws Exception {
        ExchangeRuntime runtime = start();
        SocketClient desk = SocketClient.open(runtime.wsPort());
        desk.send("{\"op\":\"subscribe\",\"symbol\":\"BTC-USD\",\"account\":\"DESK\",\"depth\":2}");
        desk.await("snapshot");

        assertEquals(201, post(runtime, order("SELL", "101.00", 1, "offer", "DESK")));
        assertEquals(201, post(runtime, order("BUY", "101.00", 1, "hit", "TAKER")));
        assertEquals("book", desk.await("book").get("type").asText());
        JsonNode trade = desk.await("trade");
        assertEquals(1, trade.get("trade").get("quantity").asInt());
        JsonNode execution = desk.await("execution");
        assertEquals("DESK", execution.get("report").get("accountId").asText());
        boolean sawTaker = false;
        JsonNode position = desk.await("position");
        assertEquals("DESK", position.get("position").get("accountId").asText());
        assertEquals("SHORT", position.get("position").get("exposure").asText());
        while (true) {
            JsonNode extra = desk.poll(200);
            if (extra == null) {
                break;
            }
            if ("execution".equals(extra.get("type").asText()) && "TAKER".equals(extra.get("report").get("accountId").asText())) {
                sawTaker = true;
            }
        }
        assertFalse(sawTaker);

        assertEquals(201, post(runtime, order("ETH-USD", "SELL", "3500.00", 1, "eth-offer", "DESK")));
        assertEquals(201, post(runtime, order("ETH-USD", "BUY", "3500.00", 1, "eth-hit", "TAKER")));
        JsonNode ether = desk.await("position");
        assertEquals("ETH-USD", ether.get("position").get("symbol").asText());
        assertEquals(-1, ether.get("position").get("netQuantity").asInt());
    }

    @Test
    void anUnknownSymbolIsAnErrorAndUnsubscribeStopsTheBook() throws Exception {
        ExchangeRuntime runtime = start();
        SocketClient socket = SocketClient.open(runtime.wsPort());
        socket.send("{\"op\":\"subscribe\",\"symbol\":\"DOGE-USD\",\"account\":\"TAKER\"}");
        JsonNode error = socket.await("error");
        assertEquals("UNKNOWN_INSTRUMENT", error.get("code").asText());

        socket.send("{\"op\":\"nope\"}");
        assertEquals("BAD_REQUEST", socket.await("error").get("code").asText());
        socket.send("not-json");
        assertEquals("BAD_REQUEST", socket.await("error").get("code").asText());

        socket.send("{\"op\":\"subscribe\",\"symbol\":\"BTC-USD\",\"account\":\"TAKER\",\"depth\":0}");
        assertEquals("BAD_REQUEST", socket.await("error").get("code").asText());

        socket.send("{\"op\":\"subscribe\",\"symbol\":\"BTC-USD\",\"account\":\"TAKER\"}");
        socket.await("snapshot");
        socket.send("{\"op\":\"ping\"}");
        assertEquals("pong", socket.await("pong").get("type").asText());
        socket.send("{\"op\":\"unsubscribe\"}");
        assertEquals("unsubscribed", socket.await("unsubscribed").get("type").asText());

        assertEquals(201, post(runtime, order("BUY", "100.00", 1, "after", "TAKER")));
        assertTrue(socket.quiet());
        socket.close();
    }

    private ExchangeRuntime start() throws Exception {
        ExchangeRuntime runtime = ExchangeRuntime.start(0, 0);
        runtimes.add(runtime);
        return runtime;
    }

    private int post(ExchangeRuntime runtime, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + runtime.httpPort() + "/api/v1/orders"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private static String order(String side, String price, long quantity, String clientOrderId, String account) {
        return order("BTC-USD", side, price, quantity, clientOrderId, account);
    }

    private static String order(String symbol, String side, String price, long quantity, String clientOrderId, String account) {
        ObjectNode node = Json.mapper().createObjectNode();
        node.put("symbol", symbol);
        node.put("side", side);
        node.put("type", "LIMIT");
        node.put("timeInForce", "GTC");
        node.put("price", price);
        node.put("quantity", quantity);
        node.put("clientOrderId", clientOrderId);
        node.put("accountId", account);
        return node.toString();
    }

    private static final class SocketClient implements WebSocket.Listener {
        private WebSocket socket;
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final StringBuilder partial = new StringBuilder();

        static SocketClient open(int port) {
            SocketClient client = new SocketClient();
            client.socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/v1/market"), client)
                    .join();
            return client;
        }

        void send(String text) {
            socket.sendText(text, true).join();
        }

        JsonNode await(String type) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() < deadline) {
                String raw = messages.poll(200, TimeUnit.MILLISECONDS);
                if (raw == null) {
                    continue;
                }
                JsonNode node = Json.mapper().readTree(raw);
                if (type.equals(node.path("type").asText())) {
                    return node;
                }
            }
            throw new AssertionError("timed out waiting for " + type);
        }

        JsonNode poll(long millis) throws Exception {
            String raw = messages.poll(millis, TimeUnit.MILLISECONDS);
            return raw == null ? null : Json.mapper().readTree(raw);
        }

        boolean quiet() throws Exception {
            return messages.poll(200, TimeUnit.MILLISECONDS) == null;
        }

        void close() {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join();
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(Long.MAX_VALUE);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                messages.add(partial.toString());
                partial.setLength(0);
            }
            return null;
        }
    }
}
