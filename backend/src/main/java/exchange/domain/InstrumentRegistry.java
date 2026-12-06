package exchange.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The set of instruments the engine will accept. Lookup is case-insensitive;
 * the stored symbol is the canonical uppercase form.
 */
public final class InstrumentRegistry {
    private final Map<String, Instrument> bySymbol;

    public InstrumentRegistry(Collection<Instrument> instruments) {
        Map<String, Instrument> map = new LinkedHashMap<>();
        for (Instrument instrument : instruments) {
            Instrument previous = map.putIfAbsent(instrument.symbol(), instrument);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate symbol " + instrument.symbol());
            }
        }
        this.bySymbol = Collections.unmodifiableMap(map);
    }

    public static InstrumentRegistry defaults() {
        return new InstrumentRegistry(List.of(
                new Instrument("BTC-USD", "Bitcoin / US Dollar", 2, 1, 1),
                new Instrument("ETH-USD", "Ether / US Dollar", 2, 1, 1),
                new Instrument("XAU-USD", "Gold / US Dollar", 2, 10, 1)
        ));
    }

    public Optional<Instrument> find(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(bySymbol.get(symbol.trim().toUpperCase()));
    }

    public List<Instrument> all() {
        return List.copyOf(bySymbol.values());
    }
}
