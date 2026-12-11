package exchange.unmarshal;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.EngineGateway;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;
import exchange.ingress.IngressEvent;
import exchange.ingress.IngressHandler;
import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;
import exchange.replicate.ReplicationStatus;
import exchange.replicate.Replicator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnmarshallGatewayTest {
    @Test
    void theBookAppliesTheDecodedCommand() {
        try (EngineGateway gateway = EngineGateway.create()) {
            MatchResult maker = gateway.submit(limit(Side.SELL, "100.50", 4, "maker"));
            MatchResult taker = gateway.submit(limit(Side.BUY, "100.50", 4, "taker"));
            assertEquals(1, taker.trades().size());
            assertEquals("100.50", Price.format(taker.trades().get(0).priceTicks(), 2));

            UnmarshalStatus status = gateway.unmarshalStatus();
            assertEquals(2L, status.decoded());
            assertEquals(0L, status.rejected());
            assertEquals(0L, status.malformed());
            assertNull(status.lastReject());
            DecodedCommand command = status.command();
            JournalRecord newest = gateway.journalSnapshot().entries().get(1);
            assertEquals(newest.index(), command.index());
            assertEquals(newest.line(), command.line());
            assertEquals(Side.BUY, command.order().side());
            assertEquals("taker", command.order().clientOrderId());
            assertEquals("DESK", command.order().accountId());
            assertEquals(Price.parse("100.50", 2), command.order().priceTicks());
            assertEquals(4L, command.order().quantity());
            assertEquals(maker.order().id(), 1L);
            ReplicationStatus replica = gateway.replicationStatus();
            assertEquals(2L, replica.confirmedIndex());
            assertTrue(replica.inStep());
            assertTrue(replica.chainsEqual());
            assertTrue(replica.prefixMatches());
            assertTrue(gateway.replayJournal().agrees(), gateway.replayJournal().mismatches().toString());
        }
    }

    @Test
    void aMarketOrderDecodesWithNoPrice() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.submit(limit(Side.SELL, "100.00", 1, "maker"));
            NewOrder market = new NewOrder("BTC-USD", Side.BUY, OrderType.MARKET, TimeInForce.IOC, null, 1, null, null);
            MatchResult take = gateway.submit(market);
            assertEquals(1, take.trades().size());
            DecodedCommand command = gateway.unmarshalStatus().command();
            assertNull(command.order().priceTicks());
            assertNull(command.order().clientOrderId());
            assertNull(command.order().accountId());
            assertTrue(command.line().contains(" - "));
            assertTrue(gateway.replayJournal().agrees(), gateway.replayJournal().mismatches().toString());
        }
    }

    @Test
    void aRewrittenClaimIsRejectedAndBothChainsRewind() {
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
        MatchingEngine engine = MatchingEngine.withDefaults();
        try (EngineGateway gateway = new EngineGateway(engine, 16, List.of(), List.of(rewrite), Replicator.create())) {
            UnmarshalException error = assertThrows(
                    UnmarshalException.class,
                    () -> gateway.submit(limit(Side.BUY, "100.00", 1, "mine"))
            );
            assertEquals(UnmarshalReject.SIDE, error.reason());
            assertEquals(1L, error.index());
            assertEquals("side BUY does not match the command SELL", error.getMessage());
            assertEquals(0, engine.depth("BTC-USD", 5).bids().size());
            assertEquals(0, engine.depth("BTC-USD", 5).asks().size());
            assertEquals(0L, gateway.journalSnapshot().appended());
            assertEquals(0, gateway.journalSnapshot().pending());
            assertEquals(JournalChain.GENESIS, gateway.journalSnapshot().chain());

            ReplicationStatus refused = gateway.replicationStatus();
            assertEquals(0L, refused.confirmedIndex());
            assertEquals(0L, refused.rejected());
            assertEquals(0L, refused.abandoned());
            assertEquals(0L, refused.bytes());
            assertEquals(JournalChain.GENESIS, refused.confirmedChain());
            assertTrue(refused.inStep());
            assertTrue(refused.chainsEqual());
            assertTrue(refused.prefixMatches());
            assertTrue(refused.entries().isEmpty());

            UnmarshalStatus decoded = gateway.unmarshalStatus();
            assertEquals(0L, decoded.decoded());
            assertEquals(1L, decoded.rejected());
            assertEquals(0L, decoded.malformed());
            assertEquals(UnmarshalReject.SIDE, decoded.lastReject());
            assertEquals(1L, decoded.lastRejectIndex());
            assertNull(decoded.command());
            assertTrue(gateway.replayJournal().agrees());

            MatchResult accepted = gateway.submit(limit(Side.BUY, "100.00", 1, "good"));
            assertEquals(1L, accepted.order().id());
            assertEquals("good", accepted.order().clientOrderId());
            assertEquals(1, engine.depth("BTC-USD", 5).bids().size());
            assertEquals(1L, gateway.journalSnapshot().appended());
            assertEquals(1L, gateway.journalSnapshot().entries().get(0).index());
            ReplicationStatus recovered = gateway.replicationStatus();
            assertEquals(1L, recovered.confirmedIndex());
            assertEquals(0L, recovered.rejected());
            assertTrue(recovered.inStep());
            assertTrue(recovered.prefixMatches());
            UnmarshalStatus after = gateway.unmarshalStatus();
            assertEquals(1L, after.decoded());
            assertEquals(1L, after.rejected());
            assertEquals(UnmarshalReject.SIDE, after.lastReject());
            assertEquals("good", after.command().order().clientOrderId());
            assertEquals(gateway.journalSnapshot().entries().get(0).line(), after.command().line());
            assertTrue(gateway.replayJournal().agrees(), gateway.replayJournal().mismatches().toString());
        }
    }

    @Test
    void aRewrittenCancelLeavesTheRestingOrder() {
        IngressHandler rewrite = (event, sequence) -> {
            if (event.kind() == IngressEvent.Kind.CANCEL) {
                event.cancel(event.orderId() + 50);
            }
        };
        try (EngineGateway gateway = new EngineGateway(
                MatchingEngine.withDefaults(),
                16,
                List.of(),
                List.of(rewrite),
                Replicator.create()
        )) {
            MatchResult resting = gateway.submit(limit(Side.BUY, "99.00", 2, "rest"));
            UnmarshalException error = assertThrows(UnmarshalException.class, () -> gateway.cancel(resting.order().id()));
            assertEquals(UnmarshalReject.ORDER_ID, error.reason());
            assertTrue(error.getMessage().contains(Long.toString(resting.order().id())));
            assertEquals(1, gateway.execute(engine -> engine.orders("BTC-USD", true)).size());
            assertEquals(1L, gateway.journalSnapshot().appended());
            assertEquals(1L, gateway.replicationStatus().confirmedIndex());
            assertTrue(gateway.replicationStatus().inStep());
            assertEquals(1L, gateway.unmarshalStatus().decoded());
            assertEquals(1L, gateway.unmarshalStatus().rejected());
            assertEquals(UnmarshalReject.ORDER_ID, gateway.unmarshalStatus().lastReject());
            assertEquals("rest", gateway.unmarshalStatus().command().order().clientOrderId());
            assertTrue(gateway.replayJournal().agrees(), gateway.replayJournal().mismatches().toString());
        }
    }

    @Test
    void readsAreNotDecodedAndTheStatusDoesNotEnterTheRing() {
        try (EngineGateway gateway = EngineGateway.create()) {
            gateway.execute(engine -> engine.depth("BTC-USD", 5));
            assertEquals(0L, gateway.unmarshalStatus().decoded());
            assertEquals(0L, gateway.journalSnapshot().appended());
            long processed = gateway.status().processed();
            for (int i = 0; i < 20; i++) {
                gateway.unmarshalStatus();
                gateway.replicationStatus();
            }
            assertEquals(processed, gateway.status().processed());
            assertNull(gateway.unmarshalStatus().command());
        }
    }

    @Test
    void aHandlerAheadOfTheJournalIsNotDecoded() {
        IngressHandler halt = (event, sequence) -> {
            if (event.kind() == IngressEvent.Kind.ENTER) {
                throw new IllegalStateException("halted before the journal");
            }
        };
        try (EngineGateway gateway = new EngineGateway(MatchingEngine.withDefaults(), 8, List.of(halt))) {
            assertThrows(IllegalStateException.class, () -> gateway.submit(limit(Side.BUY, "100.00", 1, "halted")));
            assertEquals(0L, gateway.unmarshalStatus().decoded());
            assertEquals(0L, gateway.unmarshalStatus().rejected());
            assertEquals(0L, gateway.journalSnapshot().appended());
            assertEquals(0L, gateway.replicationStatus().confirmedIndex());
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
