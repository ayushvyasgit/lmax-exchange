# Latency report

The matching engine does not read a clock. A probe outside the book times the caller's round trip and publishes a histogram. The trading screen shows that report. The live book is not the book being measured.

## What is timed

`POST /api/v1/latency` starts one probe on a daemon thread named `latency-probe`. The probe builds a private `MatchingEngine`, a private input ring, and a private output ring. It does not call the gateway that serves orders.

Five paths are measured, after a warmup that runs the same commands and drops those times:

| Path | What the sample includes |
| --- | --- |
| `MATCH` | A one-level IOC take on the engine, on the probe thread. No ring, no journal, no output publish. |
| `READ` | Top of book through the input ring. A read is not a journal command, so the replica and the output ring are not on this path. |
| `REST` | A good-till-cancel bid that rests below the offer. The sample waits for the journal line, the replica checksum, and the decode, then the match, then the copy onto the output ring. |
| `TAKE` | A one-level IOC take through that same path. The offer was planted before the measurement. |
| `CANCEL` | The ids are planted before the clock starts. The sample is only the cancel, through the same path as a rest. |

The output processor encodes on its own thread. That encode is not inside the sample. The sample ends when the business-logic thread marks the input slot ready, which is after it has published the output slot.

Prices are integer ticks: an offer at `65000.00` and a bid at `64000.00`. Both are on the tick for BTC-USD, ETH-USD, and XAU-USD. The offer rests on `DESK`. The take uses `TAKER`. A bid that crosses would fail the probe rather than be reported as a rest.

Each path checks the result. A take must fill one lot. A rest must stay `NEW`. A cancel must be `CANCELLED` with no trade. A read must still show the offer. The first miss is the path's fault, the report's `ok` flag is false, and the histogram still contains every sample that ran.

## Histogram

Samples are non-negative nanoseconds. Each power of two from 1 ns up to 2^40 ns is split into 32 sub-buckets. Zero has its own bucket. Anything at or above 2^40 ns shares one tail.

The count, the sum, the minimum, and the maximum are exact. A percentile uses rank `ceil(quantile * count)`, counting from 1, and interpolates halfway through that rank's share of its bucket. Quantile 0 is the minimum and quantile 1 is the maximum. The interpolated value is then clamped to those two samples, so a published percentile never sits outside the recorded range. A constant sample therefore reports that sample at every percentile, even though the raw bucket is wider than one nanosecond.

Throughput is the measured iterations divided by the wall time of that path's loop. The histogram update sits in the loop and outside the sample. `totalElapsedNanos` on the report also includes warmup and the orders planted for the cancels.

The default plan is 20 warmup iterations and 200 measured iterations. A request may ask for up to 200 warmup iterations and 2,000 measured iterations. The button on the screen sends the default.

## HTTP

`GET /api/v1/latency` returns the last finished report and whether a probe is still running. It does not enter the live input ring.

`POST /api/v1/latency` accepts `{ "iterations", "warmup", "symbol" }`. Missing fields use the defaults. An unknown symbol is `404` and starts nothing. A count outside the cap is `400`. A second start while a probe is inside its measurement is `409` with `PROBE_BUSY`. A start that is accepted returns `202` before the probe finishes. The body is whatever report is currently published, with `running` set from the flag at that moment. Poll `GET` until `running` is false and `ran` is true.

An empty body is accepted and uses the defaults. The live journal length and the live ingress counters do not move.

## Screen

The strip under the replica polls the report. Measure posts a probe for the symbol selected in the header and waits until a newer report arrives. The table lists p50, p99, p99.9, and throughput. Choosing a path draws the occupied buckets and the sentence for that path. A fault replaces the headline. The strip does not enter an order on the live book.

## JMH

`./gradlew jmh` runs two classes.

`MatchingBenchmark.liftOne` is throughput for the direct take. `liftOneSample` is the same take in nanoseconds.

`DisruptorBenchmark` is sample time for take, rest, read, and cancel on a private gateway. The cancel's resting order is planted as invocation setup, so it is not part of that sample. The rest benchmark leaves each bid on the book, and the level gets deeper as the trial runs.

CI does not run either class. A number from JMH and a number from the probe are both measurements of this process on the machine that ran them. They are not a service target.

## What this is not

The probe is one thread submitting one command at a time. It does not measure a full ring, a slow consumer, or the socket write. It does not include the HTTP parse. Restarting the process drops the report with everything else that is not in the journal directory. The report is not in that directory.
