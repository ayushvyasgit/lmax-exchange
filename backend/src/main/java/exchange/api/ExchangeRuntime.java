package exchange.api;

import exchange.api.ws.MarketDataHub;
import exchange.api.ws.MarketSocketServer;
import exchange.engine.EngineGateway;
import exchange.engine.MatchingEngine;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The HTTP API and the market-data socket, sharing one business-logic thread.
 * The socket is the live book. HTTP remains the way to enter and cancel orders.
 */
public final class ExchangeRuntime implements AutoCloseable {
    private final EngineGateway gateway;
    private final ExchangeHttpServer http;
    private final MarketSocketServer market;
    private final MarketDataHub hub;

    public static ExchangeRuntime start(int httpPort, int wsPort) throws IOException {
        return start(httpPort, wsPort, null);
    }

    /**
     * {@code journalDir} is the durable journal and snapshot directory.
     * Null keeps both in memory, which is what the tests use.
     */
    public static ExchangeRuntime start(int httpPort, int wsPort, Path journalDir) throws IOException {
        MatchingEngine engine = MatchingEngine.withDefaults();
        MarketDataHub hub = new MarketDataHub();
        engine.setMarketListener(hub.listener());
        EngineGateway gateway = journalDir == null ? new EngineGateway(engine) : EngineGateway.open(engine, journalDir);
        ExchangeHttpServer http = null;
        try {
            http = ExchangeHttpServer.startShared(httpPort, gateway, hub::status);
            MarketSocketServer market = MarketSocketServer.start(wsPort, gateway, hub);
            return new ExchangeRuntime(gateway, http, market, hub);
        } catch (IOException | RuntimeException ex) {
            if (http != null) {
                http.close();
            }
            gateway.close();
            hub.close();
            throw ex;
        }
    }

    private ExchangeRuntime(
            EngineGateway gateway,
            ExchangeHttpServer http,
            MarketSocketServer market,
            MarketDataHub hub
    ) {
        this.gateway = gateway;
        this.http = http;
        this.market = market;
        this.hub = hub;
    }

    public int httpPort() {
        return http.port();
    }

    public int wsPort() {
        return market.port();
    }

    @Override
    public void close() {
        market.close();
        http.close();
        gateway.close();
        hub.close();
    }
}
