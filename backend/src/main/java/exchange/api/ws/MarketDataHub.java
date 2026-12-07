package exchange.api.ws;

import exchange.engine.EngineGateway;
import exchange.engine.MarketListener;
import exchange.engine.MarketUpdate;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Fans market updates out to sockets. Subscribe and publish both run on the
 * business-logic thread, so a snapshot cannot miss the command that follows it.
 * The socket write itself happens on the session's writer thread.
 */
public final class MarketDataHub implements MarketListener {
    public static final int DEFAULT_DEPTH = 15;
    public static final int DEFAULT_TRADES = 30;
    public static final int MAX_DEPTH = 100;
    public static final int MAX_TRADES = 200;

    private final CopyOnWriteArrayList<MarketSession> sessions = new CopyOnWriteArrayList<>();
    private final MarketEncoder encoder = new MarketEncoder();
    private volatile EngineGateway gateway;

    public void attach(EngineGateway gateway) {
        this.gateway = gateway;
    }

    public void register(MarketSession session) {
        sessions.addIfAbsent(session);
    }

    public void unregister(MarketSession session) {
        sessions.remove(session);
    }

    public void subscribe(MarketSession session, String symbol, String account, Integer depth, Integer trades) {
        EngineGateway loop = this.gateway;
        if (loop == null) {
            throw new IllegalStateException("market hub is not attached");
        }
        loop.execute(engine -> {
            session.disarm();
            try {
                int levels = bound(depth, "depth", DEFAULT_DEPTH, 1, MAX_DEPTH);
                int prints = bound(trades, "trades", DEFAULT_TRADES, 1, MAX_TRADES);
                String snapshot = encoder.snapshot(engine, symbol, account, levels, prints);
                String canonical = engine.requireInstrument(symbol).symbol();
                String accountId = account == null || account.isBlank() ? null : engine.requireAccount(account).id();
                session.arm(new Subscription(canonical, accountId, levels));
                session.offer(snapshot);
            } catch (MatchingException ex) {
                session.offer(encoder.error(ex.code().name(), ex.getMessage()));
            } catch (IllegalArgumentException | WsProtocolException ex) {
                session.offer(encoder.error("BAD_REQUEST", ex.getMessage()));
            }
            return null;
        });
    }

    public void unsubscribe(MarketSession session) {
        EngineGateway loop = this.gateway;
        if (loop == null) {
            session.disarm();
            return;
        }
        loop.execute(engine -> {
            session.disarm();
            session.offer(encoder.unsubscribed());
            return null;
        });
    }

    public String pong() {
        return encoder.pong();
    }

    public String error(String code, String message) {
        return encoder.error(code, message);
    }

    @Override
    public void onMarket(MatchingEngine engine, MarketUpdate update) {
        for (MarketSession session : sessions) {
            Subscription view = session.subscription();
            if (view == null) {
                continue;
            }
            for (String message : encoder.incremental(engine, view, update)) {
                session.offer(message);
            }
        }
    }

    private static int bound(Integer requested, String name, int fallback, int min, int max) {
        int value = requested == null ? fallback : requested;
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
        return value;
    }
}
