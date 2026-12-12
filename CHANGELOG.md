# Changelog

All notable changes to this project are documented in this file.

The format is based on Keep a Changelog. The project will use semantic versioning once it has a numbered release.

## [Unreleased]

### Added

- Output ring. After a command matches, the business-logic thread copies the book event onto a single-producer ring and returns. A second thread encodes book, trade, execution, and position messages from that copy, so it does not read the book again. Subscribe and unsubscribe travel on the same ring: a session is armed when its snapshot is encoded and disarmed when the unsubscribe is encoded, which keeps those messages in book order. `GET /api/v1/output` returns the cursors, the occupancy meter, and the last publication without entering the input ring. The trading screen draws that ring under the input ring. A restart still forgets it.
- Unmarshalling. After the replica confirms a line, the business-logic thread decodes those bytes and applies that command. A field that disagrees with the object on the ring is rejected before the book changes: the open journal record is dropped and the replica forgets the line, so both chains rewind. `GET /api/v1/unmarshal` returns the last decoded command and the reject counters without entering the input ring. The trading screen prints that command under the replica line. A mismatch returns `409` and creates nothing.
- Replication. After the journal appends a line, a second thread recomputes the CRC-32 from those bytes and its own previous link. The business-logic thread does not match the command until that ack arrives. A refusal drops the open record, leaves the book unchanged, and counts as rejected and abandoned. `GET /api/v1/replication` returns the replica cursor, both chains, and the newest confirmed lines without entering the input ring. The trading screen shows that cursor under the journal. The replica is still inside this process: a restart forgets it with the book.
- Journal. Each enter and cancel is written as a canonical line before the book changes, then sealed with the order id, the trade ids, the reject, or the fault. A CRC-32 links each line to the previous one. `GET /api/v1/journal` returns the retained window without entering the ring. `GET /api/v1/journal/replay` applies that window to a fresh engine and reports any mismatch. The trading screen lists the tail and shows the replay verdict. The log is still the memory of this process: a restart forgets it, and a dropped prefix is not replayed.
- Input disruptor. Producers claim a preallocated slot on a multi-producer ring; the business-logic thread applies enters and cancels and writes the match result back into that slot. `GET /api/v1/ingress` reports the claim cursor, the published cursor, the consumer sequence, and one occupancy mark per slot. The trading screen draws that ring under the header.
- Account positions. Fills update a net quantity, an open cost, and realized pnl in integer ticks. `GET /api/v1/accounts` and `GET /api/v1/positions` expose the desk and taker accounts, and order entry accepts `accountId`.
- Market-data WebSocket on `/ws/v1/market`. A subscriber receives a snapshot, then book, trade, execution, and position messages. Those messages are encoded on the output processor. The socket write stays on the session writer.
- Trading screen driven by that socket: live book, live tape, working orders, positions with a live mark, and an execution report stream. Sample liquidity rests on `DESK`; the ticket defaults to `TAKER`.
- Repository scaffold, MIT license, and GitHub Actions CI that builds and tests the Java backend and the React frontend.
- Domain model for tick prices, orders, trades, depth, and execution reports. Prices parse as integer ticks and reject off-tick or non-decimal input.
- Price-time priority matching engine for limit, market, IOC, and fill-or-kill orders. Trades print at the resting price, and the same command stream replays to the same ids. Ingress is a single business-logic thread.
- REST API for order entry, cancel, depth, and the trade tape. Prices travel as decimal strings. The HTTP threads hand every command to the single business-logic thread.
- Trading screen with an order ticket, a polled order book and trade tape, and a working-order blotter. Clicking a price prepares the opposite side of the ticket. Sample liquidity rests a non-crossing ladder, including the gold tick.
- Architecture note for the day-1 book and the disruptor seam that replaces the business-logic thread. A JMH harness times a one-level take; a latency report is still open.
