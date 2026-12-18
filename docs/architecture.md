# Architecture

The exchange is a deterministic matching engine, an HTTP ingress, a market-data socket, and a trading screen. Orders are claimed on the input ring. The journal records each enter and cancel, a second thread confirms those bytes, and the business-logic thread decodes the confirmed line before the book changes. The matching rules do not read the clock, so a replay of the same lines produces the same ids.

## What runs today

```
browser --REST-->  ExchangeHttpServer  --claim-->  input ring  -->  business-logic thread
browser --WS---->  MarketSocketServer --subscribe-->     |  journal, replica ack, unmarshall, match
                         ^                               |
                    writer thread                   output ring --> output-processor
                                              replica-processor         |
                                                                   encode, then the session queue
```

`ExchangeHttpServer` uses the JDK HTTP server. Its threads parse JSON and format responses. Order entry and cancel are copied into a preallocated `IngressEvent` and published on the input ring. Reads still go through `EngineGateway.execute`, which is the same ring with an `APPLY` command, so the book stays single-threaded. The consumer thread is named `business-logic-processor`. The book has no locks.

The ring is multi-producer. Each HTTP thread claims the next sequence with a CAS, fills the slot, and publishes an availability flag. The consumer does not move past a gap: a later sequence that was published first stays invisible until the earlier claim is published. The publisher then spins until the slot's ready sequence matches the claim, copies the `MatchResult` (or the failure) out, and marks the slot taken. Only then does the consumer advance its gating sequence, which is what allows that physical slot to be claimed again. A full ring parks the producer until the gating sequence moves. That park is counted as backpressure on `GET /api/v1/ingress`.

Stages in front of the match implement `IngressHandler`. They run on the consumer, in order, and they do not receive the engine. `MatchingHandler` is the only stage that calls it, and it runs last. A handler that throws rejects the command before the book changes.

When the process is given a directory, the business-logic thread appends each sealed line to `journal.log` and writes each snapshot under `snapshots/`. The append happens after the book has changed and before the caller is released, and it does not change the journal line. Startup reads that directory before the business-logic thread accepts commands. It installs the newest snapshot whose suffix is still in the file and applies only those later lines. A file that still begins at the first command, and has no usable snapshot, is replayed from the start. A dropped prefix with no covering snapshot refuses to start. The in-memory journal and the replica are then seeded with the retained tail, so the next command continues the chain. `GET /api/v1/durability` reads the cursor the writer publishes and does not enter the input ring.

The journal is the stage before replication. On an enter or a cancel it appends one canonical line and links it to the previous line with a CRC-32. Reads (`APPLY`) and skipped claims are not commands, so they are not logged and they are not replicated. The replication stage then copies that line onto a single-producer ring. The `replica-processor` thread recomputes the checksum from the previous link and the line bytes. It refuses a gap, a duplicate index, a previous link that is not its cursor, a checksum that does not match the bytes, or a blank, broken, or oversized line. The business-logic thread waits on that ack, keyed by the ring ticket so a refused index can be offered again. Only an accept is durable. The unmarshall stage then decodes that confirmed line and compares it with the object on the ring. The first differing field is the reason: symbol, side, type, time in force, price, quantity, client order id, account, prevention, order id, or kind. A line that is not a command is `LINE`. `MatchingEngine` applies the decoded command, not the object the producer wrote. A disagreement asks the replica to forget that index and drops the open journal record, so both chains rewind and the book does not change. A replica refusal still drops the open record before the decode, counts the attempt as abandoned, and returns the error to the caller. After the match, an observer on the business-logic thread seals the outcome onto the record: the order id, the status, the trade ids, the reject reason, or the fault. Sealing does not change the line the checksum covers. A handler ahead of the journal that throws leaves the log, the replica, and the book unchanged. The retained window holds 4096 records on both sides. `GET /api/v1/journal`, `GET /api/v1/replication`, and `GET /api/v1/unmarshal` read snapshots published by those threads and do not enter the input ring. `GET /api/v1/journal/replay` decodes the sealed lines into a fresh engine and compares order ids, trade ids, rejects, and faults. A dropped prefix, or a record that is still open, is checksummed and is not applied. `POST /api/v1/snapshots` runs on the business-logic thread and stores the book, the positions, and the id cursors at the sealed journal index. The ring keeps eight images. `GET /api/v1/snapshots` reads that ring and does not enter the input ring. `GET /api/v1/snapshots/{id}/check` does enter it, because it reads the live book: a fresh engine is given the image, the journal lines after that index are applied, and the result has to equal the live book. When the retained window still starts at the first command, those lines are also replayed on their own and have to equal the image. A snapshot older than a dropped prefix is a gap and is not applied. A command the replica refused, or a line the unmarshaller rejected, is not in the log, so replay does not see it.

`MarketSocketServer` speaks a small RFC 6455 subset on the next port (`WS_PORT` or `--ws-port`, default HTTP+1). The reader decodes masked client frames. Subscribe runs on the business-logic thread only long enough to copy the book into a snapshot publication and publish it on the output ring. The output processor, named `output-processor`, encodes that snapshot and only then arms the session, so a later command cannot be delivered first and an earlier one cannot be dropped. Unsubscribe is the same kind of publication: the session is disarmed when that event is encoded, after every market event published before it. The listener must not call back into the engine and must not write the socket itself. A session writer drains a bounded queue; a slow consumer is closed, which does not fill the output ring. A full output ring does park the book, and that park is counted on `GET /api/v1/output`. The dev server proxies `/ws` to the socket port.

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

Orders carry an account and a self-trade mode. A blank account is `DESK`. `TAKER` is the other built-in account. Unknown accounts are rejected before an order id is consumed. A missing mode is `ALLOW`. A trade applies the aggressor fill first, then the resting fill, at the same sequence. When one account is on both sides and the mode is `ALLOW`, the two legs net, and the order of the legs is part of the result. `CANCEL_RESTING`, `CANCEL_AGGRESSOR`, `CANCEL_BOTH`, and `DECREMENT` remove that overlap without a print. The plan is computed before the book changes, so a fill-or-kill that cannot print in full is rejected and nothing is cancelled. Positions keep the open cost in tick-times-lot units. The average is that cost divided by the open quantity, truncating toward zero. Closing a slice removes `openCost * closing / openQuantity` of the cost. Unrealized pnl uses the open cost, not the truncated average. The mark is the integer mid, else the only side, else the last trade.

## HTTP contract

Accepted orders return `201` with `{ order, trades, reports }`. Business rejects return `422` with the same shape and `order.status = REJECTED`. Malformed JSON, a bad price string, and a missing field return `400` with `{ code, message }` and create nothing. Unknown symbols and unknown orders return `404`. A replica refusal returns `503` with the replica's reason (`CHECKSUM`, `LINK`, `GAP`, `CLOSED`, and the others) and creates nothing: the open journal line is dropped before the book changes. A decoded command that disagrees with the object on the ring returns `409` with the field name (`SIDE`, `PRICE`, `LINE`, and the others) and creates nothing: the open record is dropped and the replica forgets the line.

`GET /api/v1/orders?symbol=BTC-USD&working=true` is the blotter. `working=false` includes fills, cancels, and rejects for the life of the process. Terminal orders are not yet capped.

Sequences on the book advance for accepts, trades, cancels, and rejects. An empty book that has never been touched has sequence 0.

## The screen

The Vite app proxies `/api` and `/health` to port 8080 and `/ws` to port 8081. The screen subscribes to one symbol and one account. The snapshot replaces the book, the tape, working orders, positions, and recent reports. Later messages update them in place. A book message recomputes unrealized pnl from the open cost and the live touch, using the same mid rule as the server. Clicking an ask prepares a buy limit at that price. Clicking a bid prepares a sell. The ticket repeats the tick and lot checks before the request leaves the browser. REST is still how an order is entered or cancelled. If the app is constructed without a socket, it polls instead, which is what the screen tests do.

The strip under the header polls `GET /api/v1/ingress`. That read does not enter the ring, so the meter is not counting itself. The occupancy string is one character per physical slot: `.` free, `+` claimed and not yet published, `#` published and not yet consumed. The screen folds that string into 64 buckets. A published slot wins its bucket over a claimed one. The counters are enters, cancels, reads (`APPLY` commands such as depth and the order blotter), faults, and parks. The last enter or cancel is kept separately, so a later read does not wipe it. Cursors on one poll can disagree with the counters by a command that has been claimed and not yet published.

The output strip under that polls `GET /api/v1/output`. The meter uses the same three marks. The consumer of this ring is the marshaller, not the book. The counters are markets, snapshots, unsubscribes, messages handed to sockets, faults, and parks. The last publication is the one the book copied onto the ring. It can be a market, a snapshot, or an unsubscribe, and it can be ahead of the marshaller by the `behind` count. That read does not enter the input ring, so refreshing the meter does not itself become a market event.

The journal strip under that polls `GET /api/v1/journal?limit=16`. Entries are newest first. A row whose symbol is the selected instrument is marked. Replay calls `GET /api/v1/journal/replay` once, on the button, and the verdict says whether the fresh engine agreed. A later command makes that verdict stale until the button is pressed again.

The snapshot strip under the journal polls `GET /api/v1/snapshots`. Take snapshot posts an image of the book at the current journal index. Selecting a row loads that image and lists what is still resting on the selected symbol, plus the positions. Check recovery calls `GET /api/v1/snapshots/{id}/check`. The verdict says whether the image plus the later lines rebuild the live book. A check that is behind the log, or an index that fell behind a dropped prefix, says so until the button is pressed again.

The durable strip under that polls `GET /api/v1/durability`. It lists the newest sealed lines in the file and says whether this process replayed from the first line or installed a snapshot and applied the later lines. A process with no directory says a restart forgets the book. That read does not enter the input ring.

The replica strip under the journal polls `GET /api/v1/replication?limit=8`. It shows the confirmed index against the primary append count, both checksums, and the newest line the replica stored. That line is the replica's copy, compared with the journal row of the same index. While a command is open and not yet confirmed the chains differ and the strip says it is waiting. A refusal stays on the counters after the log has rewound. The brand line says reports are marshalled off the book. Under the replica line, the screen polls `GET /api/v1/unmarshal` and prints the command that was decoded from that line. A field that disagreed is named there, with the reject count. That read does not enter the ring.

The latency strip under the replica polls `GET /api/v1/latency`. Measure posts a probe for the selected symbol. The probe builds a private engine, so the live book does not move. The table is p50, p99, p99.9, and throughput for the direct take, the read, the rest, the take, and the cancel. The bars are the occupied buckets of the selected path. See `docs/latency.md`.

Sample liquidity is not a special admin endpoint. The UI posts ten good-till-cancel limits on `DESK` around a fixed mid (BTC 65000, ETH 3500, gold 2650) in one-dollar steps, which is a legal gold tick. The ticket defaults to `TAKER`. Client order ids include a nonce so the button can be pressed again.

## What is deliberately absent

- The input ring is in place, and so is the output ring. `MatchingEngine` is still free of threads, sockets, and clocks. The business-logic thread is the only caller, and the only publisher on the output ring. The replica thread and the output processor never call it. The output processor does not read the book: it encodes the copy it was handed.
- The replica is not a second machine, and the output ring is not on disk. Without a journal directory, restarting forgets the book, the log, the confirmed copy, the output ring, and every snapshot. With one, the sealed lines and the snapshot files survive, and the next start continues from the newest snapshot whose suffix is still in the file. A handler ahead of the journal remains the seam for a stage that must reject a command before either the log or the book changes. A handler after the replica ack and before the decode can still rewrite the claimed object; the unmarshaller then rejects the command and both chains rewind.
- The market socket carries a trimmed snapshot of the book on each event, not a depth delta.
- No authentication. Do not expose this process beyond a local demo.
- The latency report is a single-threaded probe of a private book. It is not a full ring, a slow consumer, or the socket write. `./gradlew jmh` is not part of CI. The report is not on disk.

## Journal line

An enter is `ENTER`, a length-prefixed symbol, the side, the type, the time in force, the price in ticks or `-`, the quantity, a length-prefixed client order id or `-`, and a length-prefixed account id or `-`. A mode other than `ALLOW` is a trailing token. A line without that token allows the trade. A cancel is `CANCEL` and the order id. The length prefix is the character count, a colon, and the characters, so a space inside a symbol does not shift the next field. Replay decodes that line. It does not trust a second copy of the command.

The chain link is the IEEE CRC-32 of the previous link, as four big-endian bytes, followed by the UTF-8 bytes of the line. Each record stores the link it was built from, so a retained window can be checked without the records that fell out of it. The first record's previous link is zero.

## Durable file

`journal.log` begins with `DURABLE 1`. A `PREFIX` line, when present, records how many commands fell out of the file and the chain they ended on. Each sealed record is then one `J1` frame. The command is a length-prefixed field inside that frame, so the journal line format above is unchanged. The checksum still covers only that command. The outcome sits after it and is not part of the link. `snapshots/` holds one file per image: the id, the journal index, the chain, and the book in integer ticks. A torn tail, or a snapshot file that does not end at `END`, is discarded. A complete journal line that does not link stays on disk and startup fails.

## Latency

The probe and the JMH classes time the direct take and the input-ring paths. The contract, the histogram, and the HTTP shape are in `docs/latency.md`. CI still does not run JMH.

## Next: position limits

Self-trade prevention is in the book. An account can still build a position without a bound. The next stage is a per-account, per-symbol limit that rejects the order before it would breach, returned on the ticket and shown beside the position. The match stays single-threaded and clock-free. `ALLOW` remains the mode that nets a same-account cross.

The gateway tests (`commandsOverlapOnTheCallerSideAndNotInsideTheBook`, `concurrentBidsLandAsOneConsistentBook`, `aFullRingParksProducersUntilTheConsumerMoves`, `theGatewayJournalsTheBookAndAReplayAgrees`, `theBookDoesNotChangeUntilTheReplicaConfirms`, `theBookAppliesTheDecodedCommand`, `aRewrittenClaimIsRejectedAndBothChainsRewind`) describe the property the input ring keeps: many producers, one writer, a consistent book, a journal line and a replica ack before the decode, the decoded command as the one that matches, and no claim past a full ring. The output tests describe the other ring: one publisher, encode off the book, and a market snapshot before any later market event. The book-snapshot tests describe the image: a restored book keeps price-time order, and that image plus the retained suffix equals the live book.

## Run

```bash
cd backend && ./gradlew test
cd backend && ./gradlew run    # journal directory data/exchange; --journal-dir off keeps it in memory
cd frontend && npm test && npm run dev
```

CI runs the backend tests and the frontend tests plus the production build. It does not run JMH.
