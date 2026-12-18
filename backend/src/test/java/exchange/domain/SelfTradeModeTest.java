package exchange.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SelfTradeModeTest {
    @Test
    void aBlankInstructionAllowsTheTrade() {
        assertEquals(SelfTradeMode.ALLOW, SelfTradeMode.canonical(null));
        assertEquals(SelfTradeMode.ALLOW, SelfTradeMode.parse(null));
        assertEquals(SelfTradeMode.ALLOW, SelfTradeMode.parse("  "));
        assertEquals(SelfTradeMode.CANCEL_RESTING, SelfTradeMode.canonical(SelfTradeMode.CANCEL_RESTING));
    }

    @Test
    void aModeNameParsesAndAnUnknownNameDoesNot() {
        assertEquals(SelfTradeMode.DECREMENT, SelfTradeMode.parse("DECREMENT"));
        assertEquals(SelfTradeMode.CANCEL_BOTH, SelfTradeMode.parse(" CANCEL_BOTH "));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> SelfTradeMode.parse("CANCEL"));
        assertEquals("unknown self-trade prevention CANCEL", error.getMessage());
    }

    @Test
    void aMissingModeOnANewOrderAllowsTheTrade() {
        NewOrder omitted = new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 100L, 1, "c1", "desk"
        );
        NewOrder explicit = new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 100L, 1, "c1", "DESK", null
        );
        assertEquals(SelfTradeMode.ALLOW, omitted.prevention());
        assertEquals(explicit, omitted);
        assertEquals("DESK", omitted.accountId());

        NewOrder decrement = new NewOrder(
                "BTC-USD", Side.SELL, OrderType.LIMIT, TimeInForce.IOC, 100L, 2, null, "TAKER", SelfTradeMode.DECREMENT
        );
        assertEquals(SelfTradeMode.DECREMENT, decrement.prevention());
        assertEquals("TAKER", decrement.accountId());
    }
}
