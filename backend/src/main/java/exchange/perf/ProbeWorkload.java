package exchange.perf;

import exchange.domain.DepthSnapshot;
import exchange.domain.NewOrder;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.EngineGateway;
import exchange.engine.MatchResult;
import exchange.engine.MatchingEngine;

/**
 * The commands a probe and the JMH harness share. Prices are integer ticks and
 * are on the tick for BTC-USD, ETH-USD, and XAU-USD. The offer rests on DESK.
 * The take lifts it from TAKER. A resting bid sits below the offer, so it does
 * not trade. None of these methods read a clock.
 */
public final class ProbeWorkload {
    public static final String SYMBOL = "BTC-USD";
    /** 65000.00 at scale 2. A legal gold tick as well. */
    public static final long OFFER_TICKS = 6_500_000L;
    /** 64000.00. Below the offer, so a buy rests. */
    public static final long BID_TICKS = 6_400_000L;

    private ProbeWorkload() {
    }

    public static MatchResult plantOffer(MatchingEngine engine, String symbol, long quantity) {
        MatchResult result = engine.submit(sell(symbol, quantity));
        requireRested(result);
        return result;
    }

    public static MatchResult plantOffer(EngineGateway gateway, String symbol, long quantity) {
        MatchResult result = gateway.submit(sell(symbol, quantity));
        requireRested(result);
        return result;
    }

    public static MatchResult lift(MatchingEngine engine, String symbol) {
        return engine.submit(buy(symbol, TimeInForce.IOC, OFFER_TICKS, "TAKER"));
    }

    public static MatchResult lift(EngineGateway gateway, String symbol) {
        return gateway.submit(buy(symbol, TimeInForce.IOC, OFFER_TICKS, "TAKER"));
    }

    public static MatchResult restBid(EngineGateway gateway, String symbol) {
        return gateway.submit(buy(symbol, TimeInForce.GTC, BID_TICKS, "DESK"));
    }

    public static MatchResult cancel(EngineGateway gateway, long orderId) {
        return gateway.cancel(orderId);
    }

    /** Top of book through the input ring. A read is not a journal command. */
    public static DepthSnapshot read(EngineGateway gateway, String symbol) {
        return gateway.execute(engine -> engine.depth(symbol, 1));
    }

    private static NewOrder sell(String symbol, long quantity) {
        return new NewOrder(symbol, Side.SELL, OrderType.LIMIT, TimeInForce.GTC, OFFER_TICKS, quantity, null, "DESK");
    }

    private static NewOrder buy(String symbol, TimeInForce timeInForce, long priceTicks, String account) {
        return new NewOrder(symbol, Side.BUY, OrderType.LIMIT, timeInForce, priceTicks, 1, null, account);
    }

    private static void requireRested(MatchResult result) {
        if (result.order().status() != OrderStatus.NEW || result.order().executedQuantity() != 0) {
            throw new IllegalStateException("offer did not rest: " + result.order().status());
        }
    }
}
