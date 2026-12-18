# LMAX Exchange

A small LMAX-style trading system: a single-threaded in-memory matching engine, a REST order-entry API, a market-data WebSocket, and a web trading screen. The engine is deterministic. The same orders, replayed in the same order, produce the same trades, ids, and positions. Clocks never enter the match.

This is a learning system. It has no authentication. With no journal directory the book and the log live in memory, and a restart forgets both. The default process writes them under `data/exchange` and, on the next start, loads the newest snapshot whose suffix is still in the file.

## Roadmap

### Foundation

- [x] Repository scaffold, license, and CI for the backend and the frontend
- [x] Domain model for instruments, orders, trades, and prices
- [x] Single-threaded price-time priority matching engine
- [x] REST order entry, cancel, depth, and trade tape
- [x] Web order ticket and live order book

### Ingress and egress

- [x] Input disruptor ring buffer receiving orders
- [x] Journaling stage
- [x] Replication stage
- [x] Unmarshalling stage
- [x] Output disruptor
- [x] Marshalling and publishing of execution reports and market data

### Event sourcing

- [x] Append-only journal and deterministic replay
- [x] Snapshots and recovery
- [x] Admin view for journal replay and snapshots

### Trading UI

- [x] WebSocket market-data feed
- [x] Live order book driven by the WebSocket feed
- [x] Live trade tape
- [x] My orders and positions
- [x] Execution report stream
- [x] Journal tail and replay check

### Performance

- [x] JMH benchmarks for the matching path
- [x] Latency and throughput report
- [x] Latency and throughput dashboard

### Risk

- [x] Self-trade prevention
- [ ] Position limits

## Layout

```
backend/    Java 21, Gradle, JUnit 5. The matching engine and HTTP API.
frontend/   TypeScript, React, Vite. The trading screen.
```

Orders are claimed on a multi-producer input ring and applied by one business-logic thread. The caller blocks on the ring slot until that thread has written the match result. The book itself has no locks.

## Run

```bash
cd backend && ./gradlew test
cd backend && ./gradlew run          # HTTP on 8080, websocket on 8081, journal in data/exchange
cd frontend && npm ci && npm test
cd frontend && npm run dev           # http://localhost:5173, proxies /api, /health, and /ws
```

Continuous integration runs both test suites, and the frontend production build, on every push and pull request.

## HTTP API

| Method | Path | Purpose |
|--------|------|---------|
| GET | `/health` | Process is up |
| GET | `/api/v1/instruments` | Tradable symbols, scale, and tick |
| POST | `/api/v1/orders` | Enter an order. `201` when accepted, `422` when the engine rejects it, `409` when the decoded line disagrees, `503` when the replica refuses the line |
| GET | `/api/v1/orders?symbol=BTC-USD&working=true` | Orders for a symbol |
| GET | `/api/v1/orders/{id}` | One order |
| DELETE | `/api/v1/orders/{id}` | Cancel a working order |
| GET | `/api/v1/books/{symbol}?depth=15` | Aggregated depth, best price first |
| GET | `/api/v1/trades?symbol=BTC-USD&limit=50` | Prints, newest first |
| GET | `/api/v1/accounts` | Desk and taker accounts |
| GET | `/api/v1/ingress` | Input-ring cursors, counters, and per-slot occupancy |
| GET | `/api/v1/journal?limit=40&symbol=BTC-USD` | Newest journal records. This read does not enter the ring |
| GET | `/api/v1/journal/replay` | Replay the sealed log into a fresh engine |
| GET | `/api/v1/replication?limit=8` | Replica cursor, both chains, and the newest confirmed lines |
| GET | `/api/v1/unmarshal` | Last decoded command and the reject counters. This read does not enter the ring |
| GET | `/api/v1/output` | Output-ring cursors, counters, and per-slot occupancy. This read does not enter the input ring |
| POST | `/api/v1/snapshots` | Capture the book, the positions, and the id cursors at the sealed journal index |
| GET | `/api/v1/snapshots` | Snapshot ring, newest first. This read does not enter the input ring |
| GET | `/api/v1/snapshots/{id}` | One image: orders, positions, resting ids, and the retained tape |
| GET | `/api/v1/snapshots/{id}/check` | Rebuild the live book from that image and the journal lines after it |
| GET | `/api/v1/durability` | File cursors, the recovery, and the newest sealed lines. This read does not enter the input ring |
| GET | `/api/v1/latency` | Last latency report. This read does not enter the input ring |
| POST | `/api/v1/latency` | Start a probe on a private book. `202` when accepted, `409` when one is already running |
| GET | `/api/v1/positions?account=TAKER` | Net positions, open cost, mark, and pnl |
| GET | `/ws/v1/market` | WebSocket market-data feed on the websocket port |

Prices are decimal strings (`"65000.00"`). Sides, types, and time-in-force values are `BUY`/`SELL`, `LIMIT`/`MARKET`, and `GTC`/`IOC`/`FOK`. A market order omits `price`. `accountId` is optional and defaults to `DESK`. `prevention` is optional and defaults to `ALLOW`. The other modes are `CANCEL_RESTING`, `CANCEL_AGGRESSOR`, `CANCEL_BOTH`, and `DECREMENT`.

Two accounts exist: `DESK` and `TAKER`. Sample liquidity rests on `DESK`. The ticket defaults to `TAKER`, so a take shows a long on one account and a short on the other. With `ALLOW`, a fill on a single account nets, and the aggressor leg is applied first. Any other mode removes a same-account overlap without a print. The mode on the incoming order is the one that applies. Realized and unrealized pnl are integer tick-times-lot amounts, formatted with the instrument scale. The mark is the truncated mid when both sides are present, otherwise the only side, otherwise the last trade.

The trading screen subscribes to `ws://<host>/ws/v1/market` (the dev server proxies `/ws` to port 8081). The socket sends a snapshot, then `book`, `trade`, `execution`, and `position` messages. Click a price to load the opposite side of the ticket: lifting an ask prepares a buy, hitting a bid prepares a sell. A strip under the header polls `GET /api/v1/ingress` and draws the input ring: claim cursor, published cursor, consumer sequence, and a meter of free, claimed, and published slots. A second strip polls `GET /api/v1/journal` and lists the newest commands. Replay asks `GET /api/v1/journal/replay` to check that a fresh engine still produces the sealed order ids, trade ids, rejects, and faults. A third strip polls `GET /api/v1/replication` and shows the replica cursor beside that chain: confirmed count, both checksums, and the newest line the replica stored. Under that line it polls `GET /api/v1/unmarshal` and prints the command decoded from those bytes: side, quantity, symbol, price, and account, or the cancel id. When the line and the object on the ring disagree, the row names the field. A fourth strip polls `GET /api/v1/output` and draws the output ring the same way as the input ring: claim cursor, published cursor, marshaller sequence, and a meter of free, claimed, and published slots. The counters are markets, snapshots, unsubscribes, messages handed to sockets, faults, and parks. The last publication can sit ahead of the marshaller. That read does not enter the input ring. A fifth strip sits under the journal. Take snapshot captures the book, the positions, and the id cursors at the sealed journal index and keeps the newest eight images. Check recovery installs that image on a fresh engine, applies the journal lines after the index, and says whether that book matches the live one. When the retained window still starts at the first command, the same check rebuilds the image from those lines. A snapshot older than a dropped prefix cannot be recovered, and the row says the index is behind the window. Listing the ring does not enter the input ring. The check does, because it reads the live book. The replica and the output ring are the memory of this process. The journal and the snapshots are too, unless the process was given a directory. The default is `data/exchange`. `JOURNAL_DIR` or `--journal-dir` selects another one, and `off` keeps the log in memory. On startup the process loads the newest snapshot whose suffix is still in the file, applies only those later lines, and continues. A log that still begins at the first command is replayed on its own. A dropped prefix with no covering snapshot refuses to start, so the book cannot issue ids the log has already used. A torn tail is discarded. A complete line that does not link is left on disk and startup fails. The command inside each frame is still the journal line. `GET /api/v1/durability` reads that cursor without entering the input ring. The trading screen lists the newest sealed lines under the snapshots and says which image this process installed. `WS_PORT` or `--ws-port` selects the socket. It defaults to the HTTP port plus one.

`GET /api/v1/latency` is the last probe. `POST /api/v1/latency` starts another one on a private engine and returns before it finishes. The probe times a direct take, a depth read, a resting limit, a one-level take, and a cancel. The three ring commands wait for the journal, the replica, and the decode, and a book change is copied onto an output ring before the caller is released. Encoding that copy is not part of the sample. The live book is not touched. The trading screen draws the five paths under the replica. Measure posts the default plan, 20 warmup iterations and 200 measured iterations, for the symbol on screen. `./gradlew jmh` times the same take and the same ring paths (`exchange.perf.MatchingBenchmark`, `exchange.perf.DisruptorBenchmark`). CI does not run it. See `docs/latency.md`.

```bash
curl -s -X POST localhost:8080/api/v1/orders \
  -H 'content-type: application/json' \
  -d '{"symbol":"BTC-USD","side":"SELL","type":"LIMIT","timeInForce":"GTC","price":"65000.00","quantity":1}'
```

## Instruments

| Symbol  | Quote | Tick        |
|---------|-------|-------------|
| BTC-USD | USD   | 0.01        |
| ETH-USD | USD   | 0.01        |
| XAU-USD | USD   | 0.10        |

Prices are integer ticks so the match never uses floating point. A BTC price of `65000.00` is `6500000` ticks at scale 2.

## Matching

The book is price-time priority. A better price stands in front of a worse one, and at the same price the earlier order is filled first. A trade prints at the resting order's price. Good-till-cancel limits rest. IOC and market orders take what is available and expire the rest, or reject when nothing crosses. A fill-or-kill order fills entirely or not at all, and a rejected one does not print.

Self-trade prevention runs in that same walk. `CANCEL_RESTING` cancels a same-account resting order and continues. `CANCEL_AGGRESSOR` stops the incoming order there. `CANCEL_BOTH` cancels the resting order and stops. `DECREMENT` removes the overlap from both orders and prints nothing. A fill-or-kill that cannot print its whole quantity is rejected, and those cancellations do not happen. A prevention report uses exec type `PREVENTED`. The quantity removed stays on the order as `preventedQuantity`. An enter line appends the mode when it is not `ALLOW`. An older line still allows the trade. The ticket selects the mode. Working orders show it, and the quantity already removed.

Commands are published onto the input ring. One business-logic thread appends each enter and cancel to the journal, then waits until a second thread has recomputed that line's CRC-32. It decodes the confirmed line and applies that command. A replica refusal, or a decoded command that disagrees with the object on the ring, drops the open record before the book changes. A disagreement also asks the replica to forget the line, so both chains rewind and a replay does not apply it. The book has no locks, and it does not read the clock. The journal line is fixed before the book changes. A CRC-32 links each line to the one before it. The retained window holds 4096 records. A dropped prefix is checksummed and is not replayed. A mismatch returns `409` with the field name (`SIDE`, `PRICE`, `LINE`, and the others) and creates nothing. After the match, the business-logic thread copies the book event onto a single-producer output ring and returns. It does not build JSON. The output processor encodes book, trade, execution, and position messages from that copy and hands them to the socket writers. A snapshot is published on the same ring before any later command, and the session is armed only when that snapshot is encoded, so a subscriber cannot miss the next print or see it early. A full output ring parks the book. One slow socket does not: it is closed. `GET /api/v1/output` reads that cursor without entering the input ring.
