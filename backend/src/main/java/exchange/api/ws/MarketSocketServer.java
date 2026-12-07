package exchange.api.ws;

import exchange.engine.EngineGateway;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Accepts WebSocket upgrades on {@link WsHandshake#PATH}. */
public final class MarketSocketServer implements AutoCloseable {
    private final ServerSocket server;
    private final MarketDataHub hub;
    private final Thread accept;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicInteger ids = new AtomicInteger();
    private final CopyOnWriteArrayList<MarketSession> sessions = new CopyOnWriteArrayList<>();

    public static MarketSocketServer start(int port, EngineGateway gateway, MarketDataHub hub) throws IOException {
        MarketSocketServer socket = new MarketSocketServer(port, gateway, hub);
        socket.accept.start();
        return socket;
    }

    private MarketSocketServer(int port, EngineGateway gateway, MarketDataHub hub) throws IOException {
        this.hub = hub;
        hub.attach(gateway);
        this.server = new ServerSocket();
        this.server.setReuseAddress(true);
        this.server.bind(new InetSocketAddress(port));
        this.accept = new Thread(this::acceptLoop, "market-accept");
        this.accept.setDaemon(true);
    }

    public int port() {
        return server.getLocalPort();
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket accepted = server.accept();
                accepted.setTcpNoDelay(true);
                MarketSession session = new MarketSession(accepted, hub, ids.incrementAndGet());
                sessions.add(session);
                session.start();
            } catch (IOException ex) {
                if (running.get()) {
                    // A single bad accept should not stop the listener.
                }
            }
        }
    }

    @Override
    public void close() {
        running.set(false);
        try {
            server.close();
        } catch (IOException ignored) {
            // Closing the listen socket unblocks accept.
        }
        for (MarketSession session : sessions) {
            session.close(1001, "server stopping");
        }
        try {
            accept.join(1_000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
