import { describe, expect, it } from "vitest";
import { validateTicket } from "./validate";

const bitcoin = { type: "LIMIT" as const, priceScale: 2, tickSize: 1, lotSize: 1 };
const gold = { type: "LIMIT" as const, priceScale: 2, tickSize: 10, lotSize: 1 };
const oil = { type: "LIMIT" as const, priceScale: 2, tickSize: 1, lotSize: 10 };

describe("validateTicket", () => {
  it("accepts a tick-aligned limit", () => {
    expect(validateTicket({ ...bitcoin, price: "100.50", quantity: "2" })).toEqual({});
  });

  it("requires a limit price and a whole quantity", () => {
    expect(validateTicket({ ...bitcoin, price: "", quantity: "1" }).price).toMatch(/price/i);
    expect(validateTicket({ ...bitcoin, price: "1", quantity: "1.5" }).quantity).toMatch(/whole number/i);
    expect(validateTicket({ ...bitcoin, price: "nope", quantity: "1" }).price).toMatch(/decimal/i);
  });

  it("rejects an off-tick gold price and an odd oil lot", () => {
    expect(validateTicket({ ...gold, price: "2650.05", quantity: "1" }).price).toMatch(/0\.10/);
    expect(validateTicket({ ...gold, price: "2650.10", quantity: "1" })).toEqual({});
    expect(validateTicket({ ...oil, price: "70.00", quantity: "5" }).quantity).toMatch(/multiple of 10/);
  });

  it("does not price-check a market order", () => {
    expect(validateTicket({ ...bitcoin, type: "MARKET", price: "", quantity: "3" })).toEqual({});
  });
});
