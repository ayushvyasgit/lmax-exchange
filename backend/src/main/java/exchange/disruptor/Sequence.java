package exchange.disruptor;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * A padded cursor. The claim cursor and the consumer cursor are written by different cores;
 * keeping each value on its own cache line stops those writes from invalidating each other.
 */
public final class Sequence extends SequenceRightPad {
    public static final long INITIAL = -1L;

    public Sequence(long initial) {
        value = initial;
    }

    public long get() {
        return (long) SequenceValue.VALUE.getVolatile(this);
    }

    public void set(long next) {
        SequenceValue.VALUE.setVolatile(this, next);
    }

    public boolean compareAndSet(long expected, long next) {
        return SequenceValue.VALUE.compareAndSet(this, expected, next);
    }

    public long addAndGet(long delta) {
        return (long) SequenceValue.VALUE.getAndAdd(this, delta) + delta;
    }
}

@SuppressWarnings("unused")
class SequenceLeftPad {
    protected long p1, p2, p3, p4, p5, p6, p7;
}

class SequenceValue extends SequenceLeftPad {
    static final VarHandle VALUE;

    static {
        try {
            VALUE = MethodHandles.lookup().findVarHandle(SequenceValue.class, "value", long.class);
        } catch (ReflectiveOperationException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    protected volatile long value;
}

@SuppressWarnings("unused")
class SequenceRightPad extends SequenceValue {
    protected long p9, p10, p11, p12, p13, p14, p15;
}
