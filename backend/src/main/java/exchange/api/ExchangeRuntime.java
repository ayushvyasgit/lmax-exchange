package exchange.api;

import exchange.api.ws.MarketDataHub;
import exchange.api.ws.MarketSocketServer;
import exchange.engine.EngineGateway;
import exchange.engine.MatchingEngine;

import java.io.IOException;

/**
 * The HTTP API and the market-data socket, sharing one business-logic thread.
 * The socket is the live book. HTTP remains the way to enter and cancel orders.
 */
public final class ExchangeRuntime implements AutoCloseable {
    private final EngineGateway gateway;
    private final ExchangeHttpServer http;
    private final MarketSocketServer market;

    public static ExchangeRuntime start(int httpPort, int wsPort) throws IOException {
        MatchingEngine engine = MatchingEngine.withDefaults();
        MarketDataHub hub = new MarketDataHub();
        engine.setMarketListener(hub);
        EngineGateway gateway = new EngineGateway(engine);
        ExchangeHttpServer http = ExchangeHttpServer.startShared(httpPort, gateway);
        MarketSocketServer market = MarketSocketServer.start(wsPort, gateway, hub);
        return new ExchangeRuntime(gateway, http, market);
    }

    private ExchangeRuntime(EngineGateway gateway, ExchangeHttpServer http, MarketSocketServer market) {
        this.gateway = gateway;
        this.http = http;
        this.market = market;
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
    }
}
