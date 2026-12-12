package exchange.api.ws;

import exchange.domain.Instrument;
import exchange.domain.Position;
import exchange.engine.EngineGateway;
import exchange.engine.MarketListener;
import exchange.engine.MatchingEngine;
import exchange.engine.MatchingException;
import exchange.output.OutputDisruptor;
import exchange.output.OutputEvent;
import exchange.output.OutputStatus;
import exchange.output.Quotes;
import exchange.output.SnapshotPublication;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Fans market updates out to sockets. Subscribe and unsubscribe are published
 * from the business-logic thread, in the same order as the book. JSON is
 * encoded on the output processor. The socket write itself happens on the
 * session's writer thread. A slow consumer is closed there, so it does not
 * fill the output ring.
 */
public final class MarketDataHub implements AutoCloseable {
    public static final int DEFAULT_DEPTH = 15;
    public static final int DEFAULT_TRADES = 30;
    public static final int MAX_DEPTH = 100;
    public static final int MAX_TRADES = 200;

    private final CopyOnWriteArrayList<MarketSession> sessions = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<Long, MarketSession> byId = new ConcurrentHashMap<>();
    private final MarketEncoder encoder = new MarketEncoder();
    private final OutputDisruptor output = new OutputDisruptor(this::marshal);
    private volatile EngineGateway gateway;

    public void attach(EngineGateway gateway) {
        this.gateway = gateway;
    }

    public MarketListener listener() {
        return output;
    }

    public OutputStatus status() {
        return output.status();
    }

    public void register(MarketSession session) {
        sessions.addIfAbsent(session);
        byId.put(session.id(), session);
    }

    public void unregister(MarketSession session) {
        sessions.remove(session);
        byId.remove(session.id(), session);
    }

    public void subscribe(MarketSession session, String symbol, String account, Integer depth, Integer trades) {
        EngineGateway loop = this.gateway;
        if (loop == null) {
            throw new IllegalStateException("market hub is not attached");
        }
        loop.execute(engine -> {
            try {
                output.publishSnapshot(capture(engine, session.id(), symbol, account, depth, trades));
            } catch (MatchingException ex) {
                session.offer(encoder.error(ex.code().name(), ex.getMessage()));
            } catch (IllegalArgumentException ex) {
                session.offer(encoder.error("BAD_REQUEST", ex.getMessage()));
            }
            return null;
        });
    }

    public void unsubscribe(MarketSession session) {
        EngineGateway loop = this.gateway;
        if (loop == null) {
            session.disarm();
            session.offer(encoder.unsubscribed());
            return;
        }
        loop.execute(engine -> {
            output.publishUnsubscribe(session.id());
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
    public void close() {
        output.close();
    }

    private int marshal(OutputEvent event) {
        return switch (event.kind()) {
            case MARKET -> fanout(event);
            case SNAPSHOT -> deliverSnapshot(event);
            case UNSUBSCRIBE -> deliverUnsubscribe(event.sessionId());
            case NONE, FAULT -> 0;
        };
    }

    private int fanout(OutputEvent event) {
        int delivered = 0;
        for (MarketSession session : sessions) {
            Subscription view = session.subscription();
            if (view == null) {
                continue;
            }
            for (String message : encoder.incremental(view, event.market())) {
                session.offer(message);
                delivered++;
            }
        }
        return delivered;
    }

    private int deliverSnapshot(OutputEvent event) {
        SnapshotPublication image = event.snapshot();
        MarketSession session = byId.get(image.sessionId());
        if (session == null) {
            return 0;
        }
        String message = encoder.snapshot(image);
        session.arm(new Subscription(image.symbol(), image.account(), image.depth()));
        session.offer(message);
        return 1;
    }

    private int deliverUnsubscribe(long sessionId) {
        MarketSession session = byId.get(sessionId);
        if (session == null) {
            return 0;
        }
        session.disarm();
        session.offer(encoder.unsubscribed());
        return 1;
    }

    private static SnapshotPublication capture(
            MatchingEngine engine,
            long sessionId,
            String symbol,
            String account,
            Integer depth,
            Integer trades
    ) {
        int levels = bound(depth, "depth", DEFAULT_DEPTH, 1, MAX_DEPTH);
        int prints = bound(trades, "trades", DEFAULT_TRADES, 1, MAX_TRADES);
        Instrument instrument = engine.requireInstrument(symbol);
        String accountId = account == null || account.isBlank() ? null : engine.requireAccount(account).id();
        List<Position> positions = accountId == null ? engine.allPositions() : engine.positions(accountId);
        return new SnapshotPublication(
                sessionId,
                instrument,
                accountId,
                levels,
                engine.depth(instrument.symbol(), levels),
                engine.trades(instrument.symbol(), prints),
                engine.orders(instrument.symbol(), true, accountId),
                Quotes.of(engine, positions),
                engine.reports(instrument.symbol(), accountId, 20)
        );
    }

    private static int bound(Integer requested, String name, int fallback, int min, int max) {
        int value = requested == null ? fallback : requested;
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
        return value;
    }
}
