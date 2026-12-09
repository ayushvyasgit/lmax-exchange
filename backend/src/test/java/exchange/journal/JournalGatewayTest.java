package exchange.journal;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.EngineGateway;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JournalGatewayTest {
    @Test
    void theGatewayJournalsTheBookAndAReplayAgrees() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.submit(limit(Side.SELL, "100.00", 2, "a"));
            gateway.submit(limit(Side.SELL, "101.00", 1, "b"));
            MatchResult take = gateway.submit(limit(Side.BUY, "101.00", 3, "c"));
            assertEquals(List.of(1L, 2L), take.trades().stream().map(trade -> trade.tradeId()).toList());
            MatchResult resting = gateway.submit(limit(Side.BUY, "99.00", 1, "d"));
            gateway.cancel(resting.order().id());
            MatchingException duplicate = assertThrows(MatchingException.class,
                    () -> gateway.submit(limit(Side.BUY, "100.00", 1, "a")));
            assertEquals(MatchingException.Code.DUPLICATE_CLIENT_ORDER_ID, duplicate.code());
            MatchResult fok = gateway.submit(new NewOrder(
                    "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.FOK,
                    Price.parse("90.00", 2), 5, "fok", "TAKER"
            ));
            assertEquals("REJECTED", fok.order().status().name());
            assertThrows(MatchingException.class, () -> gateway.cancel(50));
            MatchResult market = gateway.submit(new NewOrder(
                    "BTC-USD", Side.SELL, OrderType.MARKET, TimeInForce.IOC,
                    null, 1, "mkt", "TAKER"
            ));
            assertEquals("NO_LIQUIDITY", market.order().rejectReason().name());
            gateway.execute(engine -> engine.depth("BTC-USD", 5));

            Journal.Snapshot snapshot = gateway.journalSnapshot();
            assertEquals(9L, snapshot.appended());
            assertEquals(0L, snapshot.dropped());
            assertEquals(0, snapshot.pending());
            assertEquals(List.of(1L, 2L), snapshot.entries().get(2).outcome().tradeIds());
            assertEquals("CANCEL " + resting.order().id(), snapshot.entries().get(4).line());
            assertFalse(snapshot.entries().get(5).outcome().applied());
            ReplayReport report = gateway.replayJournal();
            assertTrue(report.agrees(), report.mismatches().toString());
            assertEquals(9, report.matched());
            assertEquals(3, gateway.instruments().size());
        }
    }

    @Test
    void aHandlerThatThrowsLeavesTheJournalAndTheBookUntouched() {
        IngressHandler halt = (event, sequence) -> {
            if (event.kind() == IngressEvent.Kind.ENTER) {
                throw new IllegalStateException("halted before the journal");
            }
        };
        try (EngineGateway gateway = new EngineGateway(MatchingEngine.withDefaults(), 8, List.of(halt))) {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> gateway.submit(limit(Side.BUY, "100.00", 1, "halted")));
            assertEquals("halted before the journal", error.getMessage());
            assertEquals(0L, gateway.journalSnapshot().appended());
            assertTrue(gateway.replayJournal().agrees());
            long bids = gateway.execute(engine -> (long) engine.depth("BTC-USD", 5).bids().size());
            assertEquals(0L, bids);
        }
    }

    @Test
    void anUnknownAccountIsAFaultTheReplayRepeats() {
        try (EngineGateway gateway = EngineGateway.create()) {
            MatchingException error = assertThrows(MatchingException.class, () -> gateway.submit(new NewOrder(
                    "ETH-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                    Price.parse("3500.00", 2), 1, "who", "NOBODY"
            )));
            assertEquals(MatchingException.Code.UNKNOWN_ACCOUNT, error.code());
            JournalRecord record = gateway.journalSnapshot().entries().get(0);
            assertEquals("UNKNOWN_ACCOUNT", record.outcome().fault());
            assertEquals("NOBODY", JournalCodec.decode(record.line()).order().accountId());
            assertTrue(gateway.replayJournal().agrees(), gateway.replayJournal().mismatches().toString());
        }
    }

    private static NewOrder limit(Side side, String price, long quantity, String clientOrderId) {
        return new NewOrder(
                "BTC-USD",
                side,
                OrderType.LIMIT,
                TimeInForce.GTC,
                Price.parse(price, 2),
                quantity,
                clientOrderId,
                "DESK"
        );
    }
}
