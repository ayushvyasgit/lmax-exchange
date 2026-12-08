# Architecture

Day 1 is a working exchange slice: a deterministic matching engine, an HTTP ingress, and a trading screen. Later days replace the ingress thread with a disruptor and put a journal under the match. The matching rules should not have to change for that.

## What runs today

```
browser --REST-->  ExchangeHttpServer  --claim-->  input ring  -->  business-logic thread  -->  MatchingEngine
browser --WS---->  MarketSocketServer --subscribe-->  same thread
                         ^                      |
                    writer thread          MarketDataHub.onMarket
```

`ExchangeHttpServer` uses the JDK HTTP server. Its threads parse JSON and format responses. Order entry and cancel are copied into a preallocated `IngressEvent` and published on the input ring. Reads still go through `EngineGateway.execute`, which is the same ring with an `APPLY` command, so the book stays single-threaded. The consumer thread is named `business-logic-processor`. The book has no locks.

The ring is multi-producer. Each HTTP thread claims the next sequence with a CAS, fills the slot, and publishes an availability flag. The consumer does not move past a gap: a later sequence that was published first stays invisible until the earlier claim is published. The publisher then spins until the slot's ready sequence matches the claim, copies the `MatchResult` (or the failure) out, and marks the slot taken. Only then does the consumer advance its gating sequence, which is what allows that physical slot to be claimed again. A full ring parks the producer until the gating sequence moves. That park is counted as backpressure on `GET /api/v1/ingress`.

Stages in front of the match implement `IngressHandler`. They run on the consumer, in order, and they do not receive the engine. `MatchingHandler` is the only stage that calls it, and it runs last. A handler that throws rejects the command before the book changes. The journal will be one of those stages. It is not wired yet.

`MarketSocketServer` speaks a small RFC 6455 subset on the next port (`WS_PORT` or `--ws-port`, default HTTP+1). The reader decodes masked client frames. Subscribe runs on the business-logic thread and enqueues a snapshot before any later command is published, so the client cannot miss a print between the snapshot and the next event. The listener must not call back into the engine and must not write the socket itself. A session writer drains a bounded queue; a slow consumer is closed. Marshalling still happens on the business-logic thread. An output disruptor would move that off the book later. The dev server proxies `/ws` to the socket port.

`MatchingEngine` is the business logic processor. It owns order ids, trade ids, and a monotonic sequence. It does not read the clock and it does not generate random numbers. Two fresh engines fed the same `NewOrder` and `cancel` calls return equal `MatchResult` values, including ids. The determinism test locks that in.

## Prices

Prices are integer ticks. `Instrument.priceScale` says how many decimal places a tick represents. BTC-USD and ETH-USD use scale 2 and tick size 1, so the tick is one cent. XAU-USD uses scale 2 and tick size 10, so the tick is ten cents. `Price.parse` rejects signs, exponents, thousands separators, trailing dots, extra fractional digits, and non-positive values. The wire format is the decimal string (`"65000.00"`). The engine never sees that string.

The UI parser in `frontend/src/lib/price.ts` follows the same rules. Keep the two in step when the scale rules change.

## The book

One `OrderBook` per symbol. Bids are a `TreeMap` ordered highest price first. Asks are ordered lowest price first. A price level is an `ArrayDeque`: the head is the oldest order and the next to be filled.

A trade always prints at the resting order's price. An aggressive buy at 105 against a resting sell at 100 prints at 100.

Resting policy:

| Order | What happens to leftover quantity |
| --- | --- |
| Limit GTC | Rests at its limit |
| Limit IOC | Expires. If nothing traded, the order is rejected `NO_LIQUIDITY` instead of being accepted and immediately expired |
| Limit FOK | Fills completely or is rejected `FOK_NOT_FILLABLE` with an unchanged book |
| Market | Never rests. Sweeps every opposite price. FOK still means all-or-nothing. Zero liquidity is `NO_LIQUIDITY` |

Validation failures that can still be represented as an order (off-tick price, odd lot, market order that carried a price) are stored as `REJECTED` and consume an order id. A duplicate client order id does not consume an id: the engine throws `MatchingException` and the HTTP layer returns 409. Client order ids are unique per symbol, trimmed, and at most 64 visible ASCII characters. The same id may be reused on another symbol. A rejected order keeps its id, so the client cannot silently retry with it.

Cancel of a missing id is 404. Cancel of an order that is not working is 409. Cancel removes the order from the middle of a level as well as from the head.

Depth is aggregated: one row per price, with quantity and order count, best price first, capped by the caller's level count. The tape keeps the newest 200 prints per symbol.

Orders carry an account. A blank account is `DESK`. `TAKER` is the other built-in account. Unknown accounts are rejected before an order id is consumed. A trade applies the aggressor fill first, then the resting fill, at the same sequence. When one account is on both sides the two legs net, and the order of the legs is part of the result. Positions keep the open cost in tick-times-lot units. The average is that cost divided by the open quantity, truncating toward zero. Closing a slice removes `openCost * closing / openQuantity` of the cost. Unrealized pnl uses the open cost, not the truncated average. The mark is the integer mid, else the only side, else the last trade.

## HTTP contract

Accepted orders return `201` with `{ order, trades, reports }`. Business rejects return `422` with the same shape and `order.status = REJECTED`. Malformed JSON, a bad price string, and a missing field return `400` with `{ code, message }` and create nothing. Unknown symbols and unknown orders return `404`.

`GET /api/v1/orders?symbol=BTC-USD&working=true` is the blotter. `working=false` includes fills, cancels, and rejects for the life of the process. Terminal orders are not yet capped.

Sequences on the book advance for accepts, trades, cancels, and rejects. An empty book that has never been touched has sequence 0.

## The screen

The Vite app proxies `/api` and `/health` to port 8080 and `/ws` to port 8081. The screen subscribes to one symbol and one account. The snapshot replaces the book, the tape, working orders, positions, and recent reports. Later messages update them in place. A book message recomputes unrealized pnl from the open cost and the live touch, using the same mid rule as the server. Clicking an ask prepares a buy limit at that price. Clicking a bid prepares a sell. The ticket repeats the tick and lot checks before the request leaves the browser. REST is still how an order is entered or cancelled. If the app is constructed without a socket, it polls instead, which is what the screen tests do.

The strip under the header polls `GET /api/v1/ingress`. That read does not enter the ring, so the meter is not counting itself. The occupancy string is one character per physical slot: `.` free, `+` claimed and not yet published, `#` published and not yet consumed. The screen folds that string into 64 buckets. A published slot wins its bucket over a claimed one. The counters are enters, cancels, reads (`APPLY` commands such as depth and the order blotter), faults, and parks. The last enter or cancel is kept separately, so a later read does not wipe it. Cursors on one poll can disagree with the counters by a command that has been claimed and not yet published.

Sample liquidity is not a special admin endpoint. The UI posts ten good-till-cancel limits on `DESK` around a fixed mid (BTC 65000, ETH 3500, gold 2650) in one-dollar steps, which is a legal gold tick. The ticket defaults to `TAKER`. Client order ids include a nonce so the button can be pressed again.

## What is deliberately absent

- The input ring is in place. `MatchingEngine` is still free of threads, sockets, and clocks. The consumer is the only caller.
- No journal and no snapshot. Restarting the process forgets the book. The brand line says the book is in memory. The handler list in front of the match is the seam the journal will use.
- No self-trade prevention. An account can trade with itself, and the position nets.
- The market socket is a direct publisher, not an output disruptor. It does not yet carry a depth delta, only a trimmed snapshot of the book.
- No authentication. Do not expose this process beyond a local demo.
- JMH is wired, but there is no published latency report. `./gradlew jmh` is not part of CI.

## Next: journaling stage

The ring is the ingress. The next stage writes the command before the book changes.

1. An `IngressHandler` in front of `MatchingHandler` appends the enter or cancel to an append-only log on the business-logic thread. The bytes hit the log before `MatchingEngine` runs. A thrown handler still leaves the book unchanged, which is the property `aStageInFrontOfTheMatchCanRejectBeforeTheBookChanges` locks in.
2. Replay is: empty engine, read records in order, `submit` / `cancel`, assert the new trade ids equal the logged ones. That is the same property the in-memory determinism test already checks.
3. A snapshot is a sequence number plus the working orders required to rebuild the book. Recovery loads the snapshot, then replays the journal after that sequence. Do this only after the journal format is stable.
4. An output ring should take over the market socket's marshalling. The socket and the screen already exist. Move JSON encoding off the business-logic thread without changing the message types, and keep REST for the ticket and cancel.

The gateway tests (`commandsOverlapOnTheCallerSideAndNotInsideTheBook`, `concurrentBidsLandAsOneConsistentBook`, `aFullRingParksProducersUntilTheConsumerMoves`) describe the property the ring keeps: many producers, one writer, a consistent book, and no claim past a full ring.

## Run

```bash
cd backend && ./gradlew test
cd backend && ./gradlew run
cd frontend && npm test && npm run dev
```

CI runs the backend tests and the frontend tests plus the production build. It does not run JMH.
