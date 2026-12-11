package exchange.unmarshal;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.journal.JournalKind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UnmarshalTrackerTest {
    @Test
    void anAcceptKeepsTheCommandAndALaterLineRejectDoesNotEraseIt() {
        UnmarshalTracker tracker = new UnmarshalTracker();
        assertEquals(UnmarshalStatus.empty(), tracker.snapshot());
        NewOrder order = new NewOrder("BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 100L, 1, "a", "DESK");
        DecodedCommand command = new DecodedCommand(1L, JournalKind.ENTER, order, 0L, "ENTER 7:BTC-USD BUY LIMIT GTC 100 1 1:a 4:DESK");
        tracker.accepted(command);
        tracker.rejected(new UnmarshalException(UnmarshalReject.LINE, 2L, "line is not a command: line is empty"));

        UnmarshalStatus status = tracker.snapshot();
        assertEquals(1L, status.decoded());
        assertEquals(1L, status.rejected());
        assertEquals(1L, status.malformed());
        assertEquals(UnmarshalReject.LINE, status.lastReject());
        assertEquals(2L, status.lastRejectIndex());
        assertEquals(command, status.command());
        assertEquals(status, tracker.snapshot());
    }

    @Test
    void aFieldRejectIsNotCountedAsMalformed() {
        UnmarshalTracker tracker = new UnmarshalTracker();
        tracker.rejected(new UnmarshalException(UnmarshalReject.PRICE, 4L, "price 2 does not match the command 1"));
        UnmarshalStatus status = tracker.snapshot();
        assertEquals(0L, status.decoded());
        assertEquals(1L, status.rejected());
        assertEquals(0L, status.malformed());
        assertNull(status.command());
        assertEquals("price 2 does not match the command 1", status.lastRejectDetail());
        assertThrows(IllegalArgumentException.class, () -> new UnmarshalStatus(0, 0, 1, null, null, 0, null));
        assertThrows(IllegalArgumentException.class, () -> new UnmarshalStatus(0, 1, 0, null, null, 0, null));
        assertThrows(NullPointerException.class, () -> tracker.accepted(null));
    }
}
