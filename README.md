# SalX Exchange: Stock Exchange Matching Engine

[![CI](https://github.com/msalman6040/stock-exchange-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/msalman6040/stock-exchange-engine/actions/workflows/ci.yml)
![Java 17](https://img.shields.io/badge/Java-17-orange)
![Spring Boot 3.3](https://img.shields.io/badge/Spring%20Boot-3.3-brightgreen)
![WebSocket](https://img.shields.io/badge/WebSocket-live%20feed-blueviolet)

A working stock exchange: a **price-time priority matching engine** written in plain Java. It processes **about 1.8 million orders per second** with sub-microsecond median latency. Around it are a REST order-entry API, a **live WebSocket market data feed** and a trading dashboard with an order book ladder, candlestick chart and trade tape.

The core uses the same design ideas as real exchanges:
- a single-writer sequencer, so the engine needs no locks
- deterministic matching, so the exchange can be rebuilt after a crash by replaying a write-ahead journal
- conflated market data, so slow clients never fall behind

> Symbols, companies and traders are fictional. Bots provide liquidity in the demo.

## Benchmark

Measured with `EngineBenchmark` on 1,000,000 random orders after a warm-up. The mix was 80% limit orders near the best price, 10% IOC and 10% market orders, from 64 traders. The machine was a 2-vCPU cloud VM running JDK 21.

| Path | Throughput | Latency per order |
|---|---|---|
| Core engine (single thread) | **~1.85 million orders/s** (434k trades) | p50 **0.16 µs** · p99 1.6 µs · p99.9 5.5 µs |
| Through the sequencer, 4 producer threads | **~960,000 orders/s** | (includes queue hand-off) |

```bash
mvn -q package -DskipTests
java -cp target/classes com.salman.exchange.bench.EngineBenchmark 1000000
```

## How matching works

| Rule | Behaviour |
|---|---|
| **Price-time priority** | Best price trades first; at the same price, the earliest order trades first |
| **Trade price** | Always the resting order's price, so the incoming order gets any price improvement |
| **Order types** | `LIMIT`, `MARKET` (never rests; any unfilled quantity is cancelled) |
| **Time in force** | `GTC` rests, `IOC` cancels the unfilled remainder, `FOK` fills completely or does nothing |
| **Self-trade prevention** | An order never trades with the same trader's resting order; the incoming remainder is cancelled |
| **Pre-trade risk checks** | Known symbol, valid trader ID, tick size, max order size ("fat finger"), and a ±20% price collar around the last trade |
| **Cancels** | Only the order's owner can cancel it |

## Architecture

```
 REST /api/orders ─┐                                   ┌─► MarketData (tickers, 1-min candles, trade tape)
 Market bots ──────┼─► SequencedEngine ─► MatchingEngine ─┼─► FeedBuffer ─► FeedPublisher ─► WebSocket /ws/market
 Benchmark ────────┘   (single writer      │   OrderBook    │                (every 250 ms, conflated)
                        thread, queue)      │   per symbol   └─► CommandJournal (write-ahead log)
                                            ▼
                                   TreeMap<price, PriceLevel>
                                   PriceLevel = FIFO queue of orders
```

**Key design decisions**

- **Single-writer principle.** Every command goes through one thread (`SequencedEngine`), so the order book is never touched by two threads at once. There are no locks on the hot path, and every command gets a total order. This is the LMAX approach.
- **Integer prices.** Prices are `long` cents (ticks) inside the engine and decimals on the API. There is no floating-point math in matching.
- **Deterministic and replayable.** The engine's output depends only on the sequence of commands and their timestamps. Accepted commands are written to a journal *before* they are applied. On startup the exchange replays the journal and rebuilds the identical books, order IDs and trades. A test proves this on 5,000 random commands.
- **Conflated market data.** Book changes mark a symbol "dirty". The publisher sends one fresh snapshot per symbol every 250 ms, however many changes there were. Each WebSocket session has a send timeout and a buffer limit, so a slow browser can't stall the feed.
- **Reads go through the sequencer too.** Book snapshots and open-order lists run on the engine thread between commands, so they are always consistent.
- **Data structures.** Each book side is a `TreeMap` of price levels (O(log n) best-price access), and each level is a FIFO `ArrayDeque`. A `HashMap` index gives O(1) order lookup for cancels.

## API

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/orders` | Place an order. Returns `201` with fills, or `422` if rejected by risk checks |
| DELETE | `/api/orders/{symbol}/{orderId}?traderId=` | Cancel your resting order |
| GET | `/api/orders?traderId=` | Your open orders |
| GET | `/api/book/{symbol}?depth=10` | Aggregated depth (price, size, order count) and spread |
| GET | `/api/trades/{symbol}` | Recent trades |
| GET | `/api/candles/{symbol}` | 1-minute OHLCV candles |
| GET | `/api/tickers` | Last, change %, high/low, volume, VWAP for every symbol |
| GET | `/api/instruments`, `/api/stats` | Listings and engine counters |
| WS | `/ws/market` | Live `book`, `trades` and `tickers` messages |

Swagger UI: `http://localhost:8080/swagger-ui.html`

```bash
curl -X POST localhost:8080/api/orders -H 'Content-Type: application/json' \
  -d '{"traderId":"sal","symbol":"SALX","side":"BUY","type":"LIMIT","timeInForce":"GTC","price":"125.10","quantity":200}'
```

## Run it

```bash
mvn spring-boot:run            # open http://localhost:8080
```

With crash recovery (journal on a Docker volume):

```bash
docker build -t salx-exchange .
docker run -p 8080:8080 -v salx-data:/data salx-exchange
```

Stop and restart the container, and the books come back exactly as they were.

## Tests

`mvn verify` runs 28 tests, and GitHub Actions runs them on every push.

- **Order book:** price-time priority, partial fills, market sweeps, IOC, FOK, cancels, self-trade prevention and depth snapshots. A **randomized test** sends 20,000 random orders and cancels and checks the book's invariants after every one: never crossed, level totals match, index in sync.
- **Engine:** every pre-trade check, collar movement, market-order handling, ownership on cancel, and the listener event sequence.
- **Concurrency:** 8 threads send 16,000 orders at once. The test checks that no order is lost or duplicated and that the book stays valid.
- **Recovery:** 5,000 random commands are journaled, replayed into a fresh engine, and the books, IDs, trade counts and open orders are compared for an identical match.
- **Market data:** VWAP, OHLC, 1-minute candle bucketing and the trade tape.
- **API (MockMvc):** trading flow, rejections, validation errors, listing and cancelling orders.

## Tech

Java 17 · Spring Boot 3.3 · Spring WebSocket · Bean Validation · springdoc-openapi · JUnit 5 · MockMvc · Docker · GitHub Actions · vanilla JavaScript + Canvas

---
Built by **Muhammad Salman**, [github.com/msalman6040](https://github.com/msalman6040)
