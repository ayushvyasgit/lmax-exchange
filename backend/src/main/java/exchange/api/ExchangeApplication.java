package exchange.api;

import java.util.concurrent.CountDownLatch;

/** Process entry point. {@code PORT} or {@code --port} selects the listen port. */
public final class ExchangeApplication {
    private ExchangeApplication() {
    }

    public static void main(String[] args) throws Exception {
        int httpPort = resolvePort(args, System.getenv("PORT"));
        int wsPort = resolveWsPort(args, System.getenv("WS_PORT"), httpPort);
        ExchangeRuntime runtime = ExchangeRuntime.start(httpPort, wsPort);
        System.out.println("LMAX exchange listening on " + runtime.httpPort() + " (websocket " + runtime.wsPort() + ")");
        CountDownLatch stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            runtime.close();
            stopped.countDown();
        }));
        stopped.await();
    }

    static int resolvePort(String[] args, String env) {
        int port = 8080;
        if (env != null && !env.isBlank()) {
            port = parsePort(env);
        }
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                if ("--port".equals(args[i])) {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("--port needs a value");
                    }
                    port = parsePort(args[++i]);
                }
            }
        }
        return port;
    }

    static int resolveWsPort(String[] args, String env, int httpPort) {
        int port = -1;
        if (env != null && !env.isBlank()) {
            port = parsePort(env);
        }
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                if ("--ws-port".equals(args[i])) {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("--ws-port needs a value");
                    }
                    port = parsePort(args[++i]);
                }
            }
        }
        if (port < 0) {
            if (httpPort == 65535) {
                throw new IllegalArgumentException("websocket port is required when the http port is 65535");
            }
            return httpPort == 0 ? 0 : httpPort + 1;
        }
        if (port != 0 && port == httpPort) {
            throw new IllegalArgumentException("websocket port must differ from the http port");
        }
        return port;
    }

    private static int parsePort(String text) {
        try {
            int port = Integer.parseInt(text);
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("port is out of range");
            }
            return port;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("port must be an integer");
        }
    }
}
