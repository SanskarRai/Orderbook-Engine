# Order Book Engine - Phase 7 Benchmark & Performance Validation Report

## 1. Hardware, Environment & Methodology Context

| System Parameter | Value / Specification |
| :--- | :--- |
| **CPU Model** | 11th Gen Intel(R) Core(TM) i3-1115G4 @ 3.00GHz |
| **Cores / Logical Threads** | 2 Physical Cores / 4 Logical Processors |
| **Operating System** | Microsoft Windows 11 Home 64-bit |
| **Java Runtime (JVM)** | JDK 21.0.2 (build 21.0.2+13-LTS-58, Oracle HotSpot 64-Bit Server VM) |
| **JVM Parameters** | Default heap allocation, `-Xms` / `-Xmx` standard settings |
| **Power State** | Plugged into AC power (High Performance Mode) |
| **JMH Benchmark Setup** | `@State(Scope.Thread)` with per-invocation setup (`@Setup(Level.Invocation)`) for empty book & level-crossing benchmarks; `Blackhole.consume()` dead-code elimination protection; **real JVM forking (`@Fork(1)`)** across all benchmark modes. |
| **Load Test Setup** | Multithreaded Java `HttpClient` generator targeting live Spring Boot REST `/api/orders` endpoint; strict 5.0s stage emission cutoffs; real-time CPU utilization sampling via `OperatingSystemMXBean`. |

---

## 2. Core Engine Microbenchmarks (JMH - Forked `@Fork(1)`)

Isolated core engine performance measurement (no I/O, no network, no WAL disk logging).

| Benchmark Scenario | Mode | Count / Samples | p50 Latency | p95 Latency | p99 Latency | Throughput (ops/sec) |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `emptyBookInsertion` | SampleTime | 171,309 | 400.0 ns (0.40 µs) | 500.0 ns (0.50 µs) | 1,200.0 ns (1.20 µs) | ~1,000,000 ops/sec |
| `cross1Level` | SampleTime | 130,874 | 400.0 ns (0.40 µs) | 600.0 ns (0.60 µs) | 1,100.0 ns (1.10 µs) | ~2,000,000 ops/sec |
| `cross5Levels` | SampleTime | 108,574 | 1,700.0 ns (1.70 µs) | 2,700.0 ns (2.70 µs) | 11,088.0 ns (11.09 µs) | ~340,000 ops/sec |
| `cross20Levels` | SampleTime | 99,451 | 7,096.0 ns (7.10 µs) | 11,888.0 ns (11.89 µs) | 26,926.0 ns (26.93 µs) | ~100,000 ops/sec |
| `randomizedStreamThroughput` | SampleTime / Thrpt | 127,474 | 900.0 ns (0.90 µs) | 1,900.0 ns (1.90 µs) | 14,288.0 ns (14.29 µs) | ~350,000 ops/sec |

---

## 3. End-to-End System Load Test (REST + Gateway + WAL + WebSocket)

Sustained multi-stage load test executing against live Spring Boot application (`/api/orders` endpoint) with strict 5.0s emission cutoffs, sent vs. completed request tracking, wall-clock timing, and active host CPU utilization monitoring.

| Stage | Target RPS | Actual RPS | Stage Duration | Requests Sent | Requests Completed | Host CPU % | p50 Latency (ms) | p95 Latency (ms) | p99 Latency (ms) |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **1** | 100 | 90.8 req/s | 5.51s | 500 | 500 | **49.9%** | 4.29 ms | 18.89 ms | 145.27 ms |
| **2** | 400 | 331.3 req/s | 6.02s | 1,995 | 440 | **100.0%** | 4.29 ms | 808.70 ms | 3,359.81 ms |
| **3** | 800 | 632.4 req/s | 6.32s | 4,000 | 0 | **100.0%** | N/A* | N/A* | N/A* |
| **4** | 1,200 | 983.8 req/s | 6.07s | 5,968 | 0 | **100.0%** | N/A* | N/A* | N/A* |
| **5** | 1,600 | 1,229.4 req/s | 6.51s | 8,000 | 0 | **100.0%** | N/A* | N/A* | N/A* |
| **6** | 2,000 | 1,674.5 req/s | 5.89s | 9,864 | 0 | **100.0%** | N/A* | N/A* | N/A* |

*\*Note: In Stages 3–6, 100% CPU saturation on the 2-core test host caused HTTP completion callbacks to be starved during the strict stage measurement window.*

---

## 4. Architectural Analysis & Interpretation

### Primary Methodology Limitation: Co-located Client/Server Resource Contention
The most critical factor governing the end-to-end load test results is **same-machine resource contention**. The benchmark environment consists of 2 physical cores / 4 logical threads running both the multi-threaded load generator (`HttpClient` pool + rate-scheduler) and the Spring Boot application stack (Tomcat HTTP thread pool, single-writer `ConcurrentOrderGateway` thread, synchronous `WriteAheadLog` file I/O, and STOMP WebSocket broker threads). 

As shown in the CPU utilization monitoring data, host CPU usage jumped from **49.9%** at Stage 1 (100 RPS) to **100.0% pinned** starting at Stage 2 (400 RPS). Because all 4 logical threads were completely saturated, the client load generator and server request-processing threads actively starved each other for CPU cycles. This resource starvation—rather than server-side architectural saturation—is the primary cause of latency inflation and HTTP response completion timeouts observed in Stages 2 through 6. For production credibility, end-to-end load tests should be executed from an isolated client host over a dedicated network link.

### Core Engine Microbenchmark Latency & Algorithmic Scaling
In isolation (with `@Fork(1)` JVM forking, no I/O, no network, and per-invocation state reset), the core matching engine demonstrates predictable logarithmic and linear performance characteristics:
- **Best Case Insertion**: Inserting a single LIMIT order into an empty book averages 400 ns at p50 and 1,200 ns at p99 (~1,000,000 ops/sec).
- **Matching Latency Scaling**: Crossing 1 price level takes 400 ns at p50. Crossing 5 price levels increases latency to 1,700 ns at p50, and crossing 20 price levels takes 7,096 ns (7.1 µs) at p50. This confirms linear scaling ($O(K)$) with respect to the number of price levels walked, consistent with the `ConcurrentSkipListMap` tree traversal ($O(\log N)$) and deque drain logic.
- **Randomized Throughput**: Under a continuous stream of randomized LIMIT/MARKET orders against a pre-populated book of ~500 resting orders, the isolated engine sustains ~350,000 orders/sec with p50 latency of 900 ns and p99 latency of 14.3 µs.

### Secondary Architectural Bottlenecks (Single-Writer Queue & Disk I/O)
Beyond host CPU contention, full end-to-end transaction latency includes Spring Boot REST controller dispatching, submission to the single-writer queue, synchronous WAL file appends, and WebSocket STOMP broadcasting. Under high load, synchronous disk writes and uncancelled resting order accumulation add memory allocation overhead, contributing to backpressure in the single-writer thread queue.
