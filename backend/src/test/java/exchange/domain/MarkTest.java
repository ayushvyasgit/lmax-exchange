package exchange.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MarkTest {
    @Test
    void midIsTheTruncatedAverageOfTheTouch() {
        DepthSnapshot depth = depth(99L, 101L);
        assertEquals(100L, Mark.price(depth, 50L));
        assertEquals(99L, Mark.price(depth(99L, null), null));
        assertEquals(101L, Mark.price(depth(null, 101L), null));
        assertEquals(77L, Mark.price(depth(null, null), 77L));
        assertNull(Mark.price(depth(null, null), null));
    }

    @Test
    void unrealizedUsesOpenCostForLongsAndShorts() {
        Position longPosition = new Position("TAKER", "BTC-USD", 2, 200, 100, 0, 2, 0, 1, 1);
        Position shortPosition = new Position("TAKER", "BTC-USD", -2, 200, 100, 5, 0, 2, 1, 2);
        Position flat = new Position("TAKER", "BTC-USD", 0, 0, 0, 9, 2, 2, 2, 3);

        assertEquals(2L, Mark.unrealized(longPosition, 101L));
        assertEquals(-2L, Mark.unrealized(longPosition, 99L));
        assertEquals(20L, Mark.unrealized(shortPosition, 90L));
        assertEquals(-20L, Mark.unrealized(shortPosition, 110L));
        assertEquals(0L, Mark.unrealized(flat, null));
        assertNull(Mark.unrealized(longPosition, null));
    }

    @Test
    void aOneTickResidualStaysInTheUnrealizedNumber() {
        Position position = new Position("TAKER", "BTC-USD", 1, 102, 102, 9, 2, 1, 3, 4);
        assertEquals(-1L, Mark.unrealized(position, 101L));
        assertThrows(IllegalArgumentException.class, () -> Mark.unrealized(position, 0L));
        assertThrows(IllegalArgumentException.class, () -> Mark.price(depth(null, null), 0L));
    }

    private static DepthSnapshot depth(Long bid, Long ask) {
        return new DepthSnapshot(
                "BTC-USD",
                1,
                bid == null ? List.of() : List.of(new DepthLevel(bid, 1, 1)),
                ask == null ? List.of() : List.of(new DepthLevel(ask, 1, 1))
        );
    }
}
