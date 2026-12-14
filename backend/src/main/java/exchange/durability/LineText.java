package exchange.durability;

/**
 * Length-prefixed fields for the durable files. A null field is {@code -}.
 * A present field is its character count, a colon, and the characters.
 * The journal command is stored as one of these fields, so the command
 * format itself does not change when the line is written to disk.
 */
final class LineText {
    static final int MAX_FIELD = 16_384;

    private LineText() {
    }

    static void appendField(StringBuilder out, String value) {
        if (value == null) {
            out.append('-');
            return;
        }
        if (value.length() > MAX_FIELD) {
            throw new DurableException("field is too long");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new DurableException("field contains a line break");
        }
        out.append(value.length()).append(':').append(value);
    }

    static final class Cursor {
        private final String line;
        private int index;

        Cursor(String line) {
            if (line == null) {
                throw new DurableException("line is empty");
            }
            this.line = line;
        }

        boolean exhausted() {
            return index >= line.length();
        }

        String token() {
            int start = index;
            while (index < line.length() && line.charAt(index) != ' ') {
                index++;
            }
            if (start == index) {
                throw new DurableException("expected a token");
            }
            return line.substring(start, index);
        }

        void space() {
            if (index >= line.length() || line.charAt(index) != ' ') {
                throw new DurableException("expected a space");
            }
            index++;
        }

        void expectEnd() {
            if (index != line.length()) {
                throw new DurableException("trailing input");
            }
        }

        String field() {
            if (index >= line.length()) {
                throw new DurableException("expected a field");
            }
            if (line.charAt(index) == '-' && (index + 1 == line.length() || line.charAt(index + 1) == ' ')) {
                index++;
                return null;
            }
            int start = index;
            if (line.charAt(index) < '0' || line.charAt(index) > '9') {
                throw new DurableException("expected a length");
            }
            while (index < line.length() && line.charAt(index) >= '0' && line.charAt(index) <= '9') {
                index++;
            }
            String digits = line.substring(start, index);
            if (digits.length() > 1 && digits.charAt(0) == '0') {
                throw new DurableException("length has a leading zero");
            }
            if (index >= line.length() || line.charAt(index) != ':') {
                throw new DurableException("expected a colon");
            }
            int length;
            try {
                length = Integer.parseInt(digits);
            } catch (NumberFormatException ex) {
                throw new DurableException("length is too large");
            }
            if (length > MAX_FIELD) {
                throw new DurableException("field is too long");
            }
            index++;
            if (index + length > line.length()) {
                throw new DurableException("field is truncated");
            }
            String value = line.substring(index, index + length);
            index += length;
            return value;
        }

        long number() {
            return canonical(token());
        }

        int hex() {
            String token = token();
            if (token.length() != 8) {
                throw new DurableException("chain must be eight hex digits");
            }
            for (int i = 0; i < token.length(); i++) {
                char c = token.charAt(i);
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
                if (!hex) {
                    throw new DurableException("chain must be eight hex digits");
                }
            }
            return (int) Long.parseLong(token, 16);
        }

        String word() {
            String token = token();
            if (!isWord(token)) {
                throw new DurableException("expected a word");
            }
            return token;
        }

        private static boolean isWord(String token) {
            if (token.isEmpty() || token.charAt(0) < 'A' || token.charAt(0) > 'Z') {
                return false;
            }
            for (int i = 1; i < token.length(); i++) {
                char c = token.charAt(i);
                boolean ok = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
                if (!ok) {
                    return false;
                }
            }
            return true;
        }

        private static long canonical(String token) {
            if (token.isEmpty() || token.equals("-") || token.indexOf('+') >= 0) {
                throw new DurableException("number is not canonical");
            }
            int digits = token.charAt(0) == '-' ? 1 : 0;
            if (digits == token.length()) {
                throw new DurableException("number is not canonical");
            }
            if (token.charAt(digits) == '0' && token.length() - digits > 1) {
                throw new DurableException("number has a leading zero");
            }
            if (token.equals("-0")) {
                throw new DurableException("number is not canonical");
            }
            try {
                return Long.parseLong(token);
            } catch (NumberFormatException ex) {
                throw new DurableException("number is not canonical");
            }
        }
    }
}
