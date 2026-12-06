import type { OrderType } from "../types";
import { formatTicks, parseDecimal } from "./price";

export interface TicketInput {
  type: OrderType;
  price: string;
  quantity: string;
  priceScale: number;
  tickSize: number;
  lotSize: number;
}

export interface TicketErrors {
  price?: string;
  quantity?: string;
}

export function validateTicket(input: TicketInput): TicketErrors {
  const errors: TicketErrors = {};
  const quantityText = input.quantity.trim();
  if (!/^\d+$/.test(quantityText)) {
    errors.quantity = "Quantity must be a positive whole number.";
  } else {
    const quantity = Number(quantityText);
    if (!Number.isSafeInteger(quantity) || quantity <= 0) {
      errors.quantity = "Quantity must be a positive whole number.";
    } else if (quantity > 1_000_000_000) {
      errors.quantity = "Quantity is too large.";
    } else if (quantity % input.lotSize !== 0) {
      errors.quantity = `Quantity must be a multiple of ${input.lotSize}.`;
    }
  }

  if (input.type === "LIMIT") {
    const price = input.price.trim();
    if (!price) {
      errors.price = "Limit orders need a price.";
    } else {
      try {
        const ticks = parseDecimal(price, input.priceScale);
        if (ticks % input.tickSize !== 0) {
          errors.price = `Price must align to the ${formatTicks(input.tickSize, input.priceScale)} tick.`;
        }
      } catch (error) {
        errors.price = error instanceof Error ? error.message : "Price must be a positive decimal.";
      }
    }
  }
  return errors;
}

export function hasErrors(errors: TicketErrors): boolean {
  return Boolean(errors.price || errors.quantity);
}
