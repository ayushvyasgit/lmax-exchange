const POW10 = [1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000];

export function pow10(scale: number): number {
  if (!Number.isInteger(scale) || scale < 0 || scale > 8) {
    throw new Error("scale must be between 0 and 8");
  }
  return POW10[scale];
}

/** Integer ticks, matching the engine's decimal parser. Rejects signs, exponents, and trailing dots. */
export function parseDecimal(text: string, scale: number): number {
  const value = text.trim();
  if (!/^(?:\d+\.\d+|\d+|\.\d+)$/.test(value)) {
    throw new Error("price must be a positive decimal");
  }
  const dot = value.indexOf(".");
  const wholePart = dot < 0 ? value : value.slice(0, dot);
  const fraction = dot < 0 ? "" : value.slice(dot + 1);
  if (fraction.length > scale) {
    throw new Error("price has more precision than the instrument allows");
  }
  const whole = wholePart.length === 0 ? 0 : Number(wholePart);
  if (!Number.isSafeInteger(whole)) {
    throw new Error("price is too large");
  }
  const factor = pow10(scale);
  const fractionalTicks = fraction.length === 0 ? 0 : Number(fraction) * pow10(scale - fraction.length);
  const ticks = whole * factor + fractionalTicks;
  if (!Number.isSafeInteger(ticks) || ticks <= 0) {
    throw new Error("price must be positive");
  }
  return ticks;
}

export function formatTicks(ticks: number, scale: number): string {
  if (!Number.isSafeInteger(ticks) || ticks < 0) {
    throw new Error("ticks must be a non-negative integer");
  }
  if (scale === 0) {
    return String(ticks);
  }
  const factor = pow10(scale);
  const whole = Math.floor(ticks / factor);
  const fraction = ticks % factor;
  return `${whole}.${String(fraction).padStart(scale, "0")}`;
}

export function formatSigned(ticks: number, scale: number): string {
  if (!Number.isSafeInteger(ticks)) {
    throw new Error("ticks must be an integer");
  }
  if (ticks < 0) {
    return `-${formatTicks(-ticks, scale)}`;
  }
  return formatTicks(ticks, scale);
}

/** Parses a pnl string. Zero is allowed; a leading minus flips the ticks. */
export function parseSigned(text: string, scale: number): number {
  const value = text.trim();
  const negative = value.startsWith("-");
  const magnitude = negative ? value.slice(1) : value;
  if (magnitude === "0" || /^0\.0+$/.test(magnitude)) {
    return 0;
  }
  const ticks = parseDecimal(magnitude, scale);
  return negative ? -ticks : ticks;
}

export function formatQuantity(quantity: number): string {
  return new Intl.NumberFormat("en-US", { maximumFractionDigits: 0 }).format(quantity);
}
