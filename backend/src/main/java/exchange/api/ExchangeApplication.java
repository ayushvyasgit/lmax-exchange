package exchange.api;

import java.util.concurrent.CountDownLatch;

/** Process entry point. {@code PORT} or {@code --port} selects the listen port. */
public final class ExchangeApplication {
    private ExchangeApplication() {
    }

    public static void main(String[] args) throws Exception {
        ExchangeHttpServer server = ExchangeHttpServer.start(resolvePort(args, System.getenv("PORT")));
        System.out.println("LMAX exchange listening on " + server.port());
        CountDownLatch stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.close();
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
