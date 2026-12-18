export type Side = "BUY" | "SELL";
export type OrderType = "LIMIT" | "MARKET";
export type TimeInForce = "GTC" | "IOC" | "FOK";
export type SelfTradeMode = "ALLOW" | "CANCEL_RESTING" | "CANCEL_AGGRESSOR" | "CANCEL_BOTH" | "DECREMENT";
export type OrderStatus =
  | "NEW"
  | "PARTIALLY_FILLED"
  | "FILLED"
  | "CANCELLED"
  | "EXPIRED"
  | "REJECTED";
export type ExecType = "NEW" | "TRADE" | "CANCELLED" | "EXPIRED" | "REJECTED" | "PREVENTED";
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
  prevention?: SelfTradeMode;
  preventedQuantity?: number;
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
  prevention?: SelfTradeMode;
  preventedQuantity?: number;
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
  prevention?: SelfTradeMode;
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

export type RingCell = "free" | "claimed" | "published";

/** A sample of the input ring. Cursors are sequences; the occupancy string is one mark per slot. */
export interface IngressStatus {
  capacity: number;
  claimCursor: number;
  publishedCursor: number;
  consumerSequence: number;
  behind: number;
  free: number;
  published: number;
  processed: number;
  entered: number;
  cancelled: number;
  applied: number;
  failed: number;
  skipped: number;
  backpressure: number;
  lastKind: string;
  lastOrderId: number;
  lastSymbol: string;
  lastStatus: string;
  lastEngineSequence: number;
  running: boolean;
  waitStrategy: string;
  occupancy: string;
}

/** A sample of the output ring. The marshaller is the consumer. Messages are texts handed to sockets. */
export interface OutputStatus {
  capacity: number;
  claimCursor: number;
  publishedCursor: number;
  consumerSequence: number;
  behind: number;
  free: number;
  published: number;
  processed: number;
  markets: number;
  snapshots: number;
  unsubscribes: number;
  messages: number;
  faults: number;
  backpressure: number;
  lastKind: string;
  lastSymbol: string;
  lastEngineSequence: number;
  lastTrades: number;
  lastReports: number;
  running: boolean;
  waitStrategy: string;
  occupancy: string;
}

export interface JournalEntry {
  index: number;
  ringSequence: number;
  kind: "ENTER" | "CANCEL";
  symbol: string | null;
  side: Side | null;
  type: OrderType | null;
  timeInForce: TimeInForce | null;
  price: string | null;
  quantity: number | null;
  clientOrderId: string | null;
  accountId: string | null;
  prevention?: SelfTradeMode | null;
  cancelOrderId: number | null;
  sealed: boolean;
  applied: boolean;
  orderId: number | null;
  status: string | null;
  engineSequence: number | null;
  tradeIds: number[];
  rejectReason: RejectReason | null;
  fault: string | null;
  faultMessage: string | null;
  line: string;
  checksum: string;
}

/** The retained journal window. Entries are newest first. */
export interface JournalSnapshot {
  capacity: number;
  appended: number;
  retained: number;
  dropped: number;
  pending: number;
  chain: string;
  entries: JournalEntry[];
}

export interface ReplayMismatch {
  index: number;
  field: string;
  expected: string;
  actual: string;
}

export interface ReplayReport {
  appended: number;
  retained: number;
  dropped: number;
  pending: number;
  chainValid: boolean;
  complete: boolean;
  compared: number;
  matched: number;
  mismatches: ReplayMismatch[];
}

/** One line the replica has confirmed for itself. */
export interface ReplicaEntry {
  index: number;
  ringSequence: number;
  checksum: string;
  line: string;
  bytes: number;
}

/**
 * The replica cursor next to the primary journal.
 * Entries are the replica's own copy, newest first.
 */
export interface ReplicationStatus {
  running: boolean;
  confirmedIndex: number;
  confirmedChain: string;
  primaryAppended: number;
  primaryChain: string;
  pending: number;
  lag: number;
  inStep: boolean;
  chainsEqual: boolean;
  prefixMatches: boolean;
  chainValid: boolean;
  rejected: number;
  abandoned: number;
  dropped: number;
  retained: number;
  lastReject: string | null;
  lastRejectDetail: string | null;
  lastRejectIndex: number;
  bytes: number;
  capacity: number;
  entries: ReplicaEntry[];
}

/** The command decoded from one confirmed journal line. */
export interface DecodedCommand {
  index: number;
  kind: "ENTER" | "CANCEL";
  symbol: string | null;
  side: Side | null;
  type: OrderType | null;
  timeInForce: TimeInForce | null;
  price: string | null;
  priceTicks: number | null;
  quantity: number | null;
  clientOrderId: string | null;
  accountId: string | null;
  prevention?: SelfTradeMode | null;
  cancelOrderId: number | null;
  line: string;
}

/**
 * The unmarshall cursor. `command` is the last line that agreed with the object
 * on the ring. A later rejection leaves that command in place.
 */
/** One retained book image, without the orders themselves. */
export interface SnapshotSummary {
  id: number;
  journalIndex: number;
  chain: string;
  nextOrderId: number;
  nextTradeId: number;
  nextSequence: number;
  orderCount: number;
  working: number;
  positionCount: number;
  tradeCount: number;
}

/** The snapshot ring. Entries are newest first. */
export interface SnapshotCatalog {
  capacity: number;
  taken: number;
  retained: number;
  dropped: number;
  entries: SnapshotSummary[];
}

export interface SnapshotBook {
  symbol: string;
  sequence: number;
  resting: number[];
  trades: Trade[];
}

/** A book image and the journal index it was taken at. */
export interface BookSnapshot extends SnapshotSummary {
  orders: Order[];
  positions: Position[];
  books: SnapshotBook[];
}

export interface SnapshotMismatch {
  scope: string;
  index: number;
  field: string;
  expected: string;
  actual: string;
}

/**
 * A recovery check. `agrees` means the image plus the later journal lines
 * rebuild the live book. `prefixChecked` means the image itself was rebuilt
 * from the log, which requires that nothing has dropped out of the window.
 */
export interface SnapshotCheck {
  id: number;
  journalIndex: number;
  chain: string;
  liveAppended: number;
  liveDropped: number;
  anchored: boolean;
  recoverable: boolean;
  prefixChecked: boolean;
  suffixApplied: number;
  suffixMatched: number;
  imageAgrees: boolean;
  agrees: boolean;
  mismatches: SnapshotMismatch[];
}

/** One sealed line in the durable file. Entries on the status are newest first. */
export interface DurableEntry {
  index: number;
  chain: string;
  line: string;
  applied: boolean;
  orderId: number;
}

/**
 * The journal file and the snapshot files beside it.
 * `enabled` is false when this process keeps the log in memory only.
 * `genesis` means the process replayed from the first line.
 * A positive `recoverySnapshotId` means it installed that image and applied the later lines.
 */
export interface DurableStatus {
  enabled: boolean;
  directory: string;
  appended: number;
  firstIndex: number;
  dropped: number;
  bytes: number;
  chain: string;
  snapshots: number;
  tornSnapshots: number;
  newestSnapshotId: number;
  newestSnapshotIndex: number;
  recoverySnapshotId: number;
  recoveryIndex: number;
  suffixApplied: number;
  suffixMatched: number;
  genesis: boolean;
  tornBytes: number;
  fault: string | null;
  entries: DurableEntry[];
}

export interface UnmarshalStatus {
  decoded: number;
  rejected: number;
  malformed: number;
  lastReject: string | null;
  lastRejectDetail: string | null;
  lastRejectIndex: number;
  command: DecodedCommand | null;
}

export type PathKind = "MATCH" | "READ" | "REST" | "TAKE" | "CANCEL";

/** One occupied latency bucket. `lowerNanos` is inclusive. */
export interface LatencyBucket {
  lowerNanos: number;
  upperNanos: number;
  count: number;
}

/**
 * One timed path. Percentiles are nanoseconds. Throughput is iterations
 * per second over that path's measurement loop.
 */
export interface PathReport {
  kind: PathKind;
  samples: number;
  elapsedNanos: number;
  throughput: number;
  minNanos: number;
  maxNanos: number;
  meanNanos: number;
  p50Nanos: number;
  p90Nanos: number;
  p99Nanos: number;
  p999Nanos: number;
  fills: number;
  failures: number;
  ok: boolean;
  fault: string | null;
  buckets: LatencyBucket[];
}

/**
 * The latest private probe. `running` means a later probe has not finished.
 * `ran` is false until the first probe returns. The live book is not in this report.
 */
export interface LatencyReport {
  ran: boolean;
  running: boolean;
  ok: boolean;
  symbol: string;
  warmup: number;
  iterations: number;
  measuredAtMillis: number;
  totalElapsedNanos: number;
  fault: string | null;
  paths: PathReport[];
}

export interface ProbeRequest {
  iterations?: number;
  warmup?: number;
  symbol?: string;
}
