package exchange.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The accounts the engine will accept. Lookup is case-insensitive;
 * the stored id is the canonical uppercase form.
 */
public final class AccountRegistry {
    private final Map<String, Account> byId;

    public AccountRegistry(Collection<Account> accounts) {
        Map<String, Account> map = new LinkedHashMap<>();
        for (Account account : accounts) {
            Account previous = map.putIfAbsent(account.id(), account);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate account " + account.id());
            }
        }
        if (map.isEmpty()) {
            throw new IllegalArgumentException("at least one account is required");
        }
        this.byId = Collections.unmodifiableMap(map);
    }

    public static AccountRegistry defaults() {
        return new AccountRegistry(List.of(
                new Account(AccountIds.DESK, "Desk"),
                new Account(AccountIds.TAKER, "Taker")
        ));
    }

    public Optional<Account> find(String id) {
        String canonical = AccountIds.canonical(id);
        if (canonical == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byId.get(canonical));
    }

    public List<Account> all() {
        return List.copyOf(byId.values());
    }
}
