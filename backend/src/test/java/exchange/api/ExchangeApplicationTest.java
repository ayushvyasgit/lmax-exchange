package exchange.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExchangeApplicationTest {
    @Test
    void portComesFromTheFlagThenTheEnvironmentThenTheDefault() {
        assertEquals(8080, ExchangeApplication.resolvePort(new String[0], null));
        assertEquals(9090, ExchangeApplication.resolvePort(new String[0], "9090"));
        assertEquals(7000, ExchangeApplication.resolvePort(new String[]{"--port", "7000"}, "9090"));
        assertThrows(IllegalArgumentException.class, () -> ExchangeApplication.resolvePort(new String[]{"--port"}, null));
        assertThrows(IllegalArgumentException.class, () -> ExchangeApplication.resolvePort(new String[0], "nope"));
        assertThrows(IllegalArgumentException.class, () -> ExchangeApplication.resolvePort(new String[0], "70000"));
    }

    @Test
    void theWebsocketPortFollowsHttpUnlessItIsSet() {
        assertEquals(8081, ExchangeApplication.resolveWsPort(new String[0], null, 8080));
        assertEquals(0, ExchangeApplication.resolveWsPort(new String[0], null, 0));
        assertEquals(9091, ExchangeApplication.resolveWsPort(new String[0], "9091", 8080));
        assertEquals(7001, ExchangeApplication.resolveWsPort(new String[]{"--ws-port", "7001"}, "9091", 8080));
        assertThrows(IllegalArgumentException.class, () -> ExchangeApplication.resolveWsPort(new String[]{"--ws-port"}, null, 8080));
        assertThrows(IllegalArgumentException.class, () -> ExchangeApplication.resolveWsPort(new String[0], "8080", 8080));
        assertThrows(IllegalArgumentException.class, () -> ExchangeApplication.resolveWsPort(new String[0], null, 65535));
    }
}
