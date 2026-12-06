import type { PlaceOrderResponse, RejectReason } from "../types";
import { formatQuantity } from "./price";

const REASONS: Record<RejectReason, string> = {
  INVALID_QUANTITY: "Quantity is not a valid lot.",
  INVALID_PRICE: "Price is off tick.",
  INVALID_ORDER: "That order is not valid.",
  INVALID_CLIENT_ORDER_ID: "Client order id is not valid.",
  FOK_NOT_FILLABLE: "Fill-or-kill could not be filled in full.",
  NO_LIQUIDITY: "Nothing to trade against.",
};

export function describeExecution(result: PlaceOrderResponse): string {
  const order = result.order;
  if (order.status === "REJECTED") {
    return order.rejectReason ? REASONS[order.rejectReason] : "Order rejected.";
  }
  const verb = order.side === "BUY" ? "Bought" : "Sold";
  if (result.trades.length === 0) {
    return `Working ${order.side.toLowerCase()} ${formatQuantity(order.leavesQuantity)} @ ${order.price ?? "market"}`;
  }
  const fills = result.trades.map((trade) => `${formatQuantity(trade.quantity)} @ ${trade.price}`).join(", ");
  if (order.leavesQuantity > 0 && order.status !== "EXPIRED" && order.status !== "CANCELLED") {
    return `${verb} ${fills}; ${formatQuantity(order.leavesQuantity)} working @ ${order.price ?? "market"}`;
  }
  if (order.status === "EXPIRED" || order.status === "CANCELLED") {
    return `${verb} ${fills}; remainder closed`;
  }
  return `${verb} ${fills}`;
}
