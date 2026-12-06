package exchange.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstrumentRegistryTest {
    @Test
    void defaultsCoverCryptoAndAWiderGoldTick() {
        InstrumentRegistry registry = InstrumentRegistry.defaults();

        assertEquals(List.of("BTC-USD", "ETH-USD", "XAU-USD"),
                registry.all().stream().map(Instrument::symbol).toList());
        assertEquals(2, registry.find("BTC-USD").orElseThrow().priceScale());
        assertEquals(1, registry.find("ETH-USD").orElseThrow().tickSize());
        assertEquals(10, registry.find("XAU-USD").orElseThrow().tickSize());
    }

    @Test
    void lookupIsCaseInsensitive() {
        InstrumentRegistry registry = InstrumentRegistry.defaults();

        assertEquals("BTC-USD", registry.find(" btc-usd ").orElseThrow().symbol());
        assertTrue(registry.find("DOGE-USD").isEmpty());
        assertTrue(registry.find(" ").isEmpty());
        assertTrue(registry.find(null).isEmpty());
    }

    @Test
    void rejectsADuplicateSymbolAfterNormalization() {
        Instrument lower = new Instrument("btc-usd", "Bitcoin", 2, 1, 1);
        Instrument upper = new Instrument("BTC-USD", "Bitcoin again", 2, 1, 1);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new InstrumentRegistry(List.of(lower, upper)));
        assertEquals("duplicate symbol BTC-USD", error.getMessage());
    }

    @Test
    void instrumentRejectsImpossibleConfiguration() {
        assertThrows(IllegalArgumentException.class,
                () -> new Instrument(" ", "Blank", 2, 1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new Instrument("ABC", " ", 2, 1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new Instrument("ABC", "Name", 9, 1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new Instrument("ABC", "Name", 2, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new Instrument("ABC", "Name", 2, 1, 0));
    }
}
