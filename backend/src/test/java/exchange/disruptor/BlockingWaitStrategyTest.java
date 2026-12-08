package exchange.disruptor;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BlockingWaitStrategyTest {
    @Test
    void aSignalReleasesAWaiterOnceTheCursorHasArrived() throws Exception {
        Sequence cursor = new Sequence(Sequence.INITIAL);
        BlockingWaitStrategy wait = new BlockingWaitStrategy();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<Long> waiter = pool.submit(() -> wait.waitFor(0, cursor, running()));
        cursor.set(0);
        wait.signalAllWhenBlocking();
        assertEquals(0L, waiter.get(2, TimeUnit.SECONDS));
        pool.shutdown();
    }

    @Test
    void aStoppedBarrierReturnsTheCursorItHas() throws Exception {
        Sequence cursor = new Sequence(2);
        BlockingWaitStrategy wait = new BlockingWaitStrategy();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<Long> waiter = pool.submit(() -> wait.waitFor(10, cursor, stopped()));
        assertEquals(2L, waiter.get(2, TimeUnit.SECONDS));
        pool.shutdown();
    }

    @Test
    void anAlertAbortsTheWait() {
        BlockingWaitStrategy wait = new BlockingWaitStrategy();
        Sequence cursor = new Sequence(Sequence.INITIAL);
        assertThrows(AlertException.class, () -> wait.waitFor(1, cursor, alerted()));
    }

    private static SequenceBarrier running() {
        return new SequenceBarrier() {
            @Override
            public void checkAlert() {
            }

            @Override
            public boolean isRunning() {
                return true;
            }
        };
    }

    private static SequenceBarrier stopped() {
        return new SequenceBarrier() {
            @Override
            public void checkAlert() {
            }

            @Override
            public boolean isRunning() {
                return false;
            }
        };
    }

    private static SequenceBarrier alerted() {
        return new SequenceBarrier() {
            @Override
            public void checkAlert() throws AlertException {
                throw new AlertException();
            }

            @Override
            public boolean isRunning() {
                return true;
            }
        };
    }
}
