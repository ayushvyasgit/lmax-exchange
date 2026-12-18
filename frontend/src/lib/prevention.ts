import type { ExecutionReport, Order, PlaceOrderResponse, SelfTradeMode } from "../types";
import { formatQuantity } from "./price";

export interface PreventionChoice {
  mode: SelfTradeMode;
  label: string;
  detail: string;
}

/** The instructions the ticket can send. Allow is the instruction an older client omits. */
export const PREVENTION_MODES: readonly PreventionChoice[] = [
  {
    mode: "ALLOW",
    label: "Allow",
    detail: "A fill against this account nets.",
  },
  {
    mode: "CANCEL_RESTING",
    label: "Cancel resting",
    detail: "Cancel a same-account resting order and keep matching.",
  },
  {
    mode: "CANCEL_AGGRESSOR",
    label: "Cancel aggressor",
    detail: "Stop this order at the first same-account resting order.",
  },
  {
    mode: "CANCEL_BOTH",
    label: "Cancel both",
    detail: "Cancel the resting order and the remainder of this order.",
  },
  {
    mode: "DECREMENT",
    label: "Decrement",
    detail: "Remove the overlap from both orders. Nothing prints.",
  },
];

export function preventionChoice(mode: SelfTradeMode | null | undefined): PreventionChoice {
  return PREVENTION_MODES.find((item) => item.mode === mode) ?? PREVENTION_MODES[0];
}

export function preventionLabel(mode: SelfTradeMode | null | undefined): string {
  return preventionChoice(mode).label;
}

export function preventionDetail(mode: SelfTradeMode | null | undefined): string {
  return preventionChoice(mode).detail;
}

/** A suffix for a command line. Allow is omitted so an older line reads the same. */
export function preventionSuffix(mode: SelfTradeMode | null | undefined): string {
  if (!mode || mode === "ALLOW") {
    return "";
  }
  return ` · ${mode}`;
}

export function preventedQuantity(order: Pick<Order, "preventedQuantity">): number {
  return order.preventedQuantity ?? 0;
}

/**
 * What the ticket banner says when prevention removed quantity or cancelled the order
 * without a print. A normal fill returns null and the caller keeps the trade text.
 */
export function describePrevention(result: PlaceOrderResponse): string | null {
  const order = result.order;
  const prevented = preventedQuantity(order);
  const restingCancelled = result.reports.filter(
    (report) => report.execType === "PREVENTED" && report.orderId !== order.id,
  ).length;
  if (result.trades.length === 0 && prevented > 0) {
    const open = order.leavesQuantity > 0 ? `, ${formatQuantity(order.leavesQuantity)} still open` : "";
    return `Self-trade prevented. ${formatQuantity(prevented)} removed${open}.`;
  }
  if (result.trades.length === 0 && order.status === "CANCELLED" && order.prevention && order.prevention !== "ALLOW") {
    return `Self-trade prevented. ${preventionLabel(order.prevention)} cancelled the order.`;
  }
  if (result.trades.length === 0 && restingCancelled > 0 && order.leavesQuantity > 0) {
    const noun = restingCancelled === 1 ? "resting order cancelled" : "resting orders cancelled";
    return `${restingCancelled} ${noun}. ${formatQuantity(order.leavesQuantity)} working @ ${order.price ?? "market"}.`;
  }
  if (restingCancelled > 0) {
    return restingCancelled === 1 ? "1 resting order cancelled." : `${restingCancelled} resting orders cancelled.`;
  }
  if (result.trades.length > 0 && prevented > 0) {
    return `${formatQuantity(prevented)} removed.`;
  }
  return null;
}

export function preventionText(report: ExecutionReport): string | null {
  if (report.execType !== "PREVENTED") {
    return null;
  }
  return report.text;
}
