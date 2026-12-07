export type Side = "BUY" | "SELL";
export type OrderType = "LIMIT" | "MARKET";
export type TimeInForce = "GTC" | "IOC" | "FOK";
export type OrderStatus =
  | "NEW"
  | "PARTIALLY_FILLED"
  | "FILLED"
  | "CANCELLED"
  | "EXPIRED"
  | "REJECTED";
export type ExecType = "NEW" | "TRADE" | "CANCELLED" | "EXPIRED" | "REJECTED";
export type RejectReason =
  | "INVALID_QUANTITY"
  | "INVALID_PRICE"
  | "INVALID_ORDER"
  | "INVALID_CLIENT_ORDER_ID"
  | "FOK_NOT_FILLABLE"
  | "NO_LIQUIDITY";

export interface Instrument {
  symbol: string;
  description: string;
  priceScale: number;
  tickSize: number;
  lotSize: number;
}

export interface Account {
  id: string;
  name: string;
}

export type Exposure = "LONG" | "SHORT" | "FLAT";

export interface Position {
  accountId: string;
  symbol: string;
  netQuantity: number;
  exposure: Exposure;
  averagePrice: string | null;
  openCost: string;
  realizedPnl: string;
  unrealizedPnl: string | null;
  markPrice: string | null;
  buyQuantity: number;
  sellQuantity: number;
  tradeCount: number;
  sequence: number;
}

export interface Order {
  id: number;
  clientOrderId: string | null;
  symbol: string;
  accountId?: string;
  side: Side;
  type: OrderType;
  timeInForce: TimeInForce;
  price: string | null;
  quantity: number;
  executedQuantity: number;
  leavesQuantity: number;
  status: OrderStatus;
  rejectReason: RejectReason | null;
  sequence: number;
}

export interface Trade {
  tradeId: number;
  symbol: string;
  price: string;
  quantity: number;
  aggressorOrderId: number;
  restingOrderId: number;
  aggressorSide: Side;
  sequence: number;
}

export interface DepthLevel {
  price: string;
  quantity: number;
  orderCount: number;
}

export interface Depth {
  symbol: string;
  sequence: number;
  bids: DepthLevel[];
  asks: DepthLevel[];
}

export interface ExecutionReport {
  orderId: number;
  clientOrderId?: string | null;
  symbol?: string;
  accountId?: string;
  execType: ExecType;
  orderStatus: OrderStatus;
  side: Side;
  type?: OrderType;
  timeInForce?: TimeInForce;
  price?: string | null;
  orderQuantity?: number;
  lastQuantity: number;
  lastPrice: string | null;
  cumulativeQuantity: number;
  leavesQuantity: number;
  tradeId: number | null;
  rejectReason: RejectReason | null;
  text: string | null;
  sequence: number;
}

export interface PlaceOrderRequest {
  symbol: string;
  side: Side;
  type: OrderType;
  timeInForce: TimeInForce;
  price?: string;
  quantity: number;
  clientOrderId?: string;
  accountId?: string;
}

export interface PlaceOrderResponse {
  order: Order;
  trades: Trade[];
  reports: ExecutionReport[];
}

export interface OrdersResponse {
  symbol: string;
  orders: Order[];
}
