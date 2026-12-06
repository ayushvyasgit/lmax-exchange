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
}
