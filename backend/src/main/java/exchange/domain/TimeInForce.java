package exchange.domain;

public enum TimeInForce {
    /** Rest until filled or cancelled. */
    GTC,
    /** Fill what is available now and expire the remainder. */
    IOC,
    /** Fill the entire quantity now, or fill nothing. */
    FOK
}
