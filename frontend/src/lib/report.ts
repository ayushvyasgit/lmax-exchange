import type { PlaceOrderResponse, RejectReason } from "../types";
import { describePrevention } from "./prevention";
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
  const prevented = describePrevention(result);
  if (prevented && result.trades.length === 0) {
    return prevented;
  }
  const verb = order.side === "BUY" ? "Bought" : "Sold";
  if (result.trades.length === 0) {
    return `Working ${order.side.toLowerCase()} ${formatQuantity(order.leavesQuantity)} @ ${order.price ?? "market"}`;
  }
  const fills = result.trades.map((trade) => `${formatQuantity(trade.quantity)} @ ${trade.price}`).join(", ");
  const extra = prevented ? ` ${prevented}` : "";
  if (order.leavesQuantity > 0 && order.status !== "EXPIRED" && order.status !== "CANCELLED") {
    const working = `${verb} ${fills}; ${formatQuantity(order.leavesQuantity)} working @ ${order.price ?? "market"}`;
    return extra ? `${working}.${extra}` : working;
  }
  if (order.status === "EXPIRED" || order.status === "CANCELLED") {
    const closed = `${verb} ${fills}; remainder closed`;
    return extra ? `${closed}.${extra}` : closed;
  }
  return extra ? `${verb} ${fills}.${extra}` : `${verb} ${fills}`;
}
