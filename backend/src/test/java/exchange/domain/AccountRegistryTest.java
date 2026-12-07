package exchange.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountRegistryTest {
    @Test
    void defaultsAreDeskAndTakerInThatOrder() {
        AccountRegistry registry = AccountRegistry.defaults();
        assertEquals(List.of("DESK", "TAKER"), registry.all().stream().map(Account::id).toList());
        assertEquals("Desk", registry.find("desk").orElseThrow().name());
        assertEquals("TAKER", registry.find(" taker ").orElseThrow().id());
        assertTrue(registry.find(" ").isEmpty());
        assertTrue(registry.find(null).isEmpty());
    }

    @Test
    void canonicalIdsRejectPunctuationAndDuplicates() {
        assertEquals("PROP_1", AccountIds.canonical("prop_1"));
        assertThrows(IllegalArgumentException.class, () -> AccountIds.canonical("desk book"));
        assertThrows(IllegalArgumentException.class, () -> AccountIds.canonical("this-id-is-too-long"));
        assertThrows(IllegalArgumentException.class, () -> new Account(" ", "Desk"));
        assertThrows(IllegalArgumentException.class, () -> new Account("DESK", " "));
        assertThrows(IllegalArgumentException.class, () -> new AccountRegistry(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new AccountRegistry(List.of(
                new Account("DESK", "One"),
                new Account("desk", "Two")
        )));
    }
}
