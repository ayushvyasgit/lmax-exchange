package exchange.domain;

/** A trading account. Positions and orders are keyed by {@link #id()}. */
public record Account(String id, String name) {
    public Account {
        id = AccountIds.canonical(id);
        if (id == null) {
            throw new IllegalArgumentException("account id is required");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("account name is required");
        }
        name = name.trim();
        if (name.length() > 40) {
            throw new IllegalArgumentException("account name is too long");
        }
    }
}
