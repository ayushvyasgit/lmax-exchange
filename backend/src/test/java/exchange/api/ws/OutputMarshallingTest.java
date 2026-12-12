package exchange.api.ws;

import com.fasterxml.jackson.databind.JsonNode;
import exchange.api.Json;
import exchange.domain.DepthSnapshot;
import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchingEngine;
import exchange.output.OutputDisruptor;
import exchange.output.OutputEvent;
import exchange.output.SnapshotPublication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutputMarshallingTest {
    private final MarketEncoder encoder = new MarketEncoder();

    @Test
    void aSnapshotIsTheBookCopiedForThatSession() throws Exception {
        MatchingEngine engine = MatchingEngine.withDefaults();
        SnapshotPublication image = new SnapshotPublication(
                3L,
                engine.requireInstrument("BTC-USD"),
                null,
                4,
                engine.depth("BTC-USD", 4),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        );
        JsonNode snapshot = Json.mapper().readTree(encoder.snapshot(image));
        assertEquals("snapshot", snapshot.get("type").asText());
        assertEquals("BTC-USD", snapshot.get("symbol").asText());
        assertTrue(snapshot.get("account").isNull());
        assertEquals(0, snapshot.get("book").get("sequence").asInt());
        assertEquals(0, snapshot.get("trades").size());
        assertEquals(0, snapshot.get("orders").size());
        assertEquals(0, snapshot.get("positions").size());
        assertEquals(0, snapshot.get("reports").size());
        assertEquals("pong", Json.mapper().readTree(encoder.pong()).get("type").asText());
        assertEquals("unsubscribed", Json.mapper().readTree(encoder.unsubscribed()).get("type").asText());
        JsonNode error = Json.mapper().readTree(encoder.error("BAD_REQUEST", "depth must be between 1 and 100"));
        assertEquals("BAD_REQUEST", error.get("code").asText());
    }

    @Test
    @Timeout(5)
    void aFillIsEncodedOffTheBookAndEachAccountHearsOnlyItsOwnReports() throws Exception {
        List<List<String>> takerEvents = new CopyOnWriteArrayList<>();
        List<List<String>> deskEvents = new CopyOnWriteArrayList<>();
        AtomicReference<String> thread = new AtomicReference<>();
        OutputDisruptor output = new OutputDisruptor(event -> {
            thread.set(Thread.currentThread().getName());
            if (event.kind() != OutputEvent.Kind.MARKET) {
                return 0;
            }
            List<String> taker = encoder.incremental(new Subscription("BTC-USD", "TAKER", 1), event.market());
            List<String> desk = encoder.incremental(new Subscription("BTC-USD", "DESK", 1), event.market());
            takerEvents.add(taker);
            deskEvents.add(desk);
            return taker.size() + desk.size();
        }, 16);
        try {
            MatchingEngine engine = MatchingEngine.withDefaults();
            engine.setMarketListener(output);
            engine.submit(order(Side.SELL, "DESK", "maker"));
            engine.submit(order(Side.BUY, "TAKER", "lift"));
            output.awaitIdle(2, TimeUnit.SECONDS);
        } finally {
            output.close();
        }

        assertEquals("output-processor", thread.get());
        assertEquals(2, takerEvents.size());
        JsonNode rested = Json.mapper().readTree(deskEvents.get(0).get(0));
        assertEquals("book", rested.get("type").asText());
        assertEquals(1, rested.get("asks").size());
        assertEquals("100.00", rested.get("asks").get(0).get("price").asText());
        assertEquals(2, rested.get("asks").get(0).get("quantity").asInt());
        assertTrue(takerEvents.get(0).stream().noneMatch(message -> message.contains("\"execution\"")));

        List<String> types = new ArrayList<>();
        boolean sawTakerOnDesk = false;
        boolean sawDeskOnTaker = false;
        for (String message : takerEvents.get(1)) {
            JsonNode node = Json.mapper().readTree(message);
            types.add(node.get("type").asText());
            if ("execution".equals(node.get("type").asText()) && "DESK".equals(node.get("report").get("accountId").asText())) {
                sawDeskOnTaker = true;
            }
            if ("position".equals(node.get("type").asText())) {
                JsonNode position = node.get("position");
                assertEquals("TAKER", position.get("accountId").asText());
                assertEquals("LONG", position.get("exposure").asText());
                assertEquals(2, position.get("netQuantity").asInt());
                assertEquals("100.00", position.get("averagePrice").asText());
                assertEquals("100.00", position.get("markPrice").asText());
                assertEquals("0.00", position.get("unrealizedPnl").asText());
                assertEquals("0.00", position.get("realizedPnl").asText());
            }
            if ("trade".equals(node.get("type").asText())) {
                assertEquals("100.00", node.get("trade").get("price").asText());
                assertEquals("BUY", node.get("trade").get("aggressorSide").asText());
            }
        }
        for (String message : deskEvents.get(1)) {
            JsonNode node = Json.mapper().readTree(message);
            if ("execution".equals(node.get("type").asText()) && "TAKER".equals(node.get("report").get("accountId").asText())) {
                sawTakerOnDesk = true;
            }
            if ("position".equals(node.get("type").asText())) {
                assertEquals("DESK", node.get("position").get("accountId").asText());
                assertEquals("SHORT", node.get("position").get("exposure").asText());
            }
        }
        assertEquals(List.of("book", "trade", "execution", "execution", "position"), types);
        assertFalse(sawDeskOnTaker);
        assertFalse(sawTakerOnDesk);
        JsonNode cleared = Json.mapper().readTree(takerEvents.get(1).get(0));
        assertEquals(0, cleared.get("asks").size());
        assertEquals(0, cleared.get("bids").size());
    }

    private static NewOrder order(Side side, String account, String clientOrderId) {
        return new NewOrder("BTC-USD", side, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 2, clientOrderId, account);
    }
}
