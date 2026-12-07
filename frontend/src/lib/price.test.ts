import { describe, expect, it } from "vitest";
import { formatQuantity, formatSigned, formatTicks, parseDecimal, parseSigned } from "./price";

describe("price ticks", () => {
  it.each([
    ["100", 2, 10000],
    ["100.5", 2, 10050],
    ["100.50", 2, 10050],
    ["0.01", 2, 1],
    [".5", 2, 50],
    ["65000.00", 2, 6_500_000],
    ["2650.10", 2, 265010],
    ["42", 0, 42],
  ])("parses %s at scale %s", (text, scale, ticks) => {
    expect(parseDecimal(text, scale)).toBe(ticks);
  });

  it.each([
    [10000, 2, "100.00"],
    [10050, 2, "100.50"],
    [1, 2, "0.01"],
    [0, 2, "0.00"],
    [265010, 2, "2650.10"],
  ])("formats %s at scale %s", (ticks, scale, text) => {
    expect(formatTicks(ticks, scale)).toBe(text);
  });

  it("formats a signed pnl and reads it back", () => {
    expect(formatSigned(0, 2)).toBe("0.00");
    expect(formatSigned(150, 2)).toBe("1.50");
    expect(formatSigned(-150, 2)).toBe("-1.50");
    expect(parseSigned("-1.50", 2)).toBe(-150);
    expect(parseSigned("0.00", 2)).toBe(0);
    expect(parseSigned("100.00", 2)).toBe(10000);
  });

  it("round-trips cents", () => {
    for (let cents = 1; cents <= 20_000; cents += 37) {
      expect(parseDecimal(formatTicks(cents, 2), 2)).toBe(cents);
    }
  });

  it.each(["", "abc", "-1", "1e2", "1.", "100.501", "0", "0.00", "1,000"])(
    "rejects %s",
    (text) => {
      expect(() => parseDecimal(text, 2)).toThrow();
    },
  );

  it("groups quantity", () => {
    expect(formatQuantity(12500)).toBe("12,500");
  });
});
