package exchange.domain;

/**
 * Account ids are short uppercase tokens. A blank id means "use the default",
 * which the engine resolves to {@link #DESK}.
 */
public final class AccountIds {
    public static final String DESK = "DESK";
    public static final String TAKER = "TAKER";
    public static final int MAX_LENGTH = 16;

    private AccountIds() {
    }

    /**
     * @return the canonical id, or null when the input is blank
     */
    public static String canonical(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String id = raw.trim().toUpperCase();
        if (id.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("account id is too long");
        }
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
            if (!ok) {
                throw new IllegalArgumentException("account id must be letters, digits, '_' or '-'");
            }
        }
        return id;
    }
}
