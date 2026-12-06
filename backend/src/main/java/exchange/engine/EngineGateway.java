package exchange.engine;

import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * The day-1 stand-in for the input disruptor. Every command runs on one
 * business-logic thread, in the order it was submitted. The book itself has no locks.
 */
public final class EngineGateway implements AutoCloseable {
    private final MatchingEngine engine;
    private final ExecutorService loop;

    public EngineGateway(MatchingEngine engine) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.loop = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "business-logic-processor");
            thread.setDaemon(true);
            return thread;
        });
    }

    public static EngineGateway create() {
        return new EngineGateway(MatchingEngine.withDefaults());
    }

    public <T> T execute(Function<MatchingEngine, T> action) {
        Future<T> future = loop.submit(() -> action.apply(engine));
        try {
            return future.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the matching engine", interrupted);
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(cause);
        }
    }

    @Override
    public void close() {
        loop.shutdown();
        try {
            if (!loop.awaitTermination(2, TimeUnit.SECONDS)) {
                loop.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            loop.shutdownNow();
        }
    }
}
