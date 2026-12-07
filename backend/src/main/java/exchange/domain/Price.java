package exchange.domain;

/**
 * Decimal prices as integer ticks. A scale of 2 means one tick is 0.01.
 * Parsing rejects anything that is not a plain positive decimal, including
 * signs, exponents, and extra fractional digits.
 */
public final class Price {
    private Price() {
    }

    public static long parse(String text, int scale) {
        requireScale(scale);
        if (text == null) {
            throw new PriceFormatException("price is required");
        }
        String value = text.trim();
        if (value.isEmpty()) {
            throw new PriceFormatException("price is required");
        }

        int dot = -1;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '.') {
                if (dot >= 0) {
                    throw new PriceFormatException("price has more than one decimal point");
                }
                dot = i;
                continue;
            }
            if (c < '0' || c > '9') {
                throw new PriceFormatException("price must be a positive decimal");
            }
        }

        String whole = dot < 0 ? value : value.substring(0, dot);
        String fraction = dot < 0 ? "" : value.substring(dot + 1);
        if ((whole.isEmpty() && fraction.isEmpty()) || (dot >= 0 && fraction.isEmpty())) {
            throw new PriceFormatException("price must be a positive decimal");
        }
        if (fraction.length() > scale) {
            throw new PriceFormatException("price has more precision than the instrument allows");
        }

        try {
            long wholeUnits = whole.isEmpty() ? 0L : Long.parseLong(whole);
            long ticks = Math.multiplyExact(wholeUnits, pow10(scale));
            if (!fraction.isEmpty()) {
                long frac = Long.parseLong(fraction);
                long fracTicks = Math.multiplyExact(frac, pow10(scale - fraction.length()));
                ticks = Math.addExact(ticks, fracTicks);
            }
            if (ticks <= 0) {
                throw new PriceFormatException("price must be positive");
            }
            return ticks;
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new PriceFormatException("price is too large");
        }
    }

    public static String formatSigned(long ticks, int scale) {
        if (ticks == Long.MIN_VALUE) {
            throw new IllegalArgumentException("ticks are out of range");
        }
        if (ticks < 0) {
            return "-" + format(-ticks, scale);
        }
        return format(ticks, scale);
    }

    public static String format(long ticks, int scale) {
        requireScale(scale);
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must be non-negative");
        }
        if (scale == 0) {
            return Long.toString(ticks);
        }
        long factor = pow10(scale);
        long whole = ticks / factor;
        long fraction = ticks % factor;
        String digits = Long.toString(fraction);
        if (digits.length() < scale) {
            digits = "0".repeat(scale - digits.length()) + digits;
        }
        return whole + "." + digits;
    }

    public static boolean isTickAligned(long ticks, long tickSize) {
        if (tickSize <= 0) {
            throw new IllegalArgumentException("tickSize must be positive");
        }
        return ticks % tickSize == 0;
    }

    private static void requireScale(int scale) {
        if (scale < 0 || scale > 8) {
            throw new IllegalArgumentException("scale must be between 0 and 8");
        }
    }

    private static long pow10(int scale) {
        long value = 1L;
        for (int i = 0; i < scale; i++) {
            value *= 10L;
        }
        return value;
    }
}
