# Order Book & Matching Engine — Consolidated Testing Strategy & Report

## 1. Full Test Inventory

Total System Test Count: **33 Passed Tests** across **9 Test Suites** (25 Backend, 8 Frontend).

| Project | Test Suite File | Test Count | Specific Invariant / Behavior Proved | Status |
| :--- | :--- | :---: | :--- | :---: |
| **Backend** | `MatchingEngineTest.java` | 10 | Proves core matching rules: strict quantity conservation ($\sum \text{qty}_{\text{submitted}} = \sum \text{qty}_{\text{traded}} + \sum \text{qty}_{\text{resting}} + \sum \text{qty}_{\text{discarded}}$), price-time FIFO priority, self-trade prevention (no-cross for same `userId`), MARKET order immediate execution, and randomized 10,000-order fuzz test invariants. | **PASS** |
| **Backend** | `ConcurrentOrderGatewayTest.java` | 2 | Proves deterministic single-writer thread queueing and thread safety under 20-thread concurrent producer stress submitting 10,000 total orders without race conditions or memory corruption. | **PASS** |
| **Backend** | `WalRecoveryTest.java` | 3 | Proves Write-Ahead Log crash recovery resilience: state restoration following abnormal termination, sequence counter continuity, and graceful handling of corrupted/truncated trailing log lines caused by mid-write crashes. | **PASS** |
| **Backend** | `OrderBookWebSocketIntegrationTest.java` | 2 | Proves end-to-end Spring Boot STOMP WebSocket integration: live order submission triggers snapshot and delta frame broadcasts to connected clients; mid-stream subscribers receive initial snapshots upon subscription. | **PASS** |
| **Backend** | `DeterministicBroadcastTest.java` | 1 | Proves deterministic single-writer completion-driven STOMP broadcast without sleep-based polling or arbitrary delays, using `CompletableFuture` fulfillment. | **PASS** |
| **Backend** | `PriceLevelDtoSerializationTest.java` | 1 | Proves JSON serialization and deserialization accuracy for decimal price levels (`PriceSerializer`/`PriceDeserializer`) ensuring exact scale formatting (`150.00`). | **PASS** |
| **Backend** | `OrderControllerValidationTest.java` | 6 | Proves REST endpoint exception mapping and HTTP boundary input validation: (1) cancelling a non-existent order returns HTTP 404, (2) double-cancelling returns HTTP 404, (3) **negative quantity returns HTTP 400 and the book is completely unmodified** (quantity conservation never at risk), (4) **zero/negative price on a LIMIT order returns HTTP 400**, (5) **LIMIT order with null price returns HTTP 400**, (6) **blank symbol returns HTTP 400**. | **PASS** |
| **Frontend** | `useOrderBook.test.ts` | 5 | Proves custom React hook state management: snapshot initialization, delta application (price level insertion, quantity updates, zero-quantity removal), sorted price level ordering, and cumulative depth calculations. | **PASS** |
| **Frontend** | `App.integration.test.tsx` | 3 | Proves frontend network protocol invariants: `App` component never issues redundant HTTP REST snapshot requests on initial connect or WebSocket reconnect, relying exclusively on automatic WebSocket snapshot-on-subscribe; verifies UI reconnecting banner state. | **PASS** |

---

## 2. Coverage Gap Analysis & Status

### Gaps Closed in Phase 8 (original)
- **REST Controller Invalid Cancellation & Exception Handling**: Added `OrderControllerValidationTest.java` to explicitly test REST controller exception mapping (`OrderNotFoundException` → HTTP 404).

### Gap Closed in Phase 8 (follow-up investigation) — was "Documented Limitation", now **FIXED**

#### REST API Order Body Schema Validation

**Pre-fix behaviour (traced through the full call stack):**

All four invalid-input paths reached the matching engine unguarded because `OrderController.submitOrder()` had no `@Valid` annotation and `OrderRequestDto` had no constraint annotations.

| Invalid Input | Pre-fix path | Pre-fix outcome |
| :--- | :--- | :--- |
| `quantity: -5` | `OrderController` → `OrderBookMessagingService` → `new Order(-5)` → book insert | **Silent corruption** — negative `originalQuantity` entered the order book, breaking quantity conservation |
| `price: 0` on LIMIT | `OrderController` → `OrderBookMessagingService` → `price.setScale(2)` → `new Order(LIMIT, 0.00)` → book insert | **Silent bug** — zero-price LIMIT order entered the book and could match against anything |
| `symbol: "   "` (blank) | `OrderBookMessagingService.submitOrder()` null-checks only (`!= null`), not blank; whitespace symbol accepted | **Silent accept** — order silently booked under whitespace key, invisible in dashboard |
| `type: LIMIT, price: null` | `OrderBookMessagingService` → `new Order(LIMIT, null)` → `IllegalArgumentException` on calling thread → no handler → **HTTP 500** | Unhandled 500, not a meaningful client error |

**Fix applied:**

1. **`pom.xml`** — added `spring-boot-starter-validation` dependency.
2. **`OrderRequestDto`** — annotated with `@NotBlank` (id, symbol, userId), `@NotNull` (side, type), `@Positive` (quantity), and the custom class-level `@LimitPriceRequired` cross-field constraint.
3. **`LimitPriceRequired` / `LimitPriceRequiredValidator`** — new cross-field constraint that rejects any LIMIT order whose price is null or ≤ 0 with a clear message.
4. **`Order` constructor** — added domain-level guards (`quantity ≤ 0` → `IllegalArgumentException`, LIMIT price `≤ 0` → `IllegalArgumentException`) as a second line of defence at the domain boundary.
5. **`OrderController`** — added `@Valid` to `submitOrder(@Valid @RequestBody ...)` and added a `MethodArgumentNotValidException` handler that returns HTTP 400 with a human-readable constraint-violation message.

**Post-fix path for all four cases:** `HTTP POST` → Spring validation fires → `MethodArgumentNotValidException` → `@ExceptionHandler` → **HTTP 400 returned before the gateway or matching engine is ever called.**

**Tests added (all 4 in `OrderControllerValidationTest`):**
- `negativeQuantityIsRejectedWith400AndBookRemainsEmpty` — asserts HTTP 400 **and** queries the book snapshot to confirm zero resting bids/asks (quantity conservation provably intact)
- `zeroPriceOnLimitOrderIsRejectedWith400` — asserts HTTP 400 for `price: 0` on LIMIT
- `nullPriceOnLimitOrderIsRejectedWith400` — asserts HTTP 400 for `price: null` on LIMIT (sent as raw JSON)
- `blankSymbolIsRejectedWith400` — asserts HTTP 400 and correct constraint message for whitespace-only symbol

### Remaining Documented Known Limitations (out-of-scope)

1. **WAL Disk Exhaustion / Unwritable Disk Handling**: The Write-Ahead Log assumes an unwritable or full disk will throw an `IOException` that halts matching engine sequence processing. Handling out-of-disk failover (e.g. secondary disk failover or circuit breaking) is outside the scope of the single-node architecture.
2. **Frontend REST Fallback Strategy**: The frontend trading dashboard relies strictly on WebSocket/STOMP streaming and automatic snapshot-on-subscribe. If the WebSocket connection fails permanently, the dashboard displays the exponential backoff reconnection banner rather than degrading to polling REST.
3. **Co-located Load Testing Resource Contention**: As documented in `BENCHMARK_RESULTS.md`, executing the multi-threaded HTTP load generator on the same 2-core host machine as the Spring Boot engine results in 100% host CPU saturation, causing client/server thread starvation at high RPS.

---

## 3. Core Testing Philosophy

The testing architecture of this project is governed by strict **correctness-first principles**:

1. **Invariant-Based Testing Over Example Testing**:
   - Rather than asserting static mock outputs, test suites validate immutable domain invariants: **quantity conservation**, **FIFO execution priority**, and **self-trade prevention**.
2. **Deterministic Synchronization**:
   - No unit or integration tests rely on `Thread.sleep()` or non-deterministic timer delays. Async operations yield `CompletableFuture` instances completed directly by the single-writer matching thread.
3. **Real Concurrency Stress Testing**:
   - Multi-threaded tests run 20 concurrent producer threads submitting 10,000 orders to stress-test the single-writer queue lock-free semantics and prove thread safety under load.
4. **Crash Recovery & Malformed Input Resilience**:
   - Persistence tests verify crash recovery from raw disk logs, explicitly proving that incomplete or truncated trailing lines from mid-write crashes are safely ignored without corrupting prior state.
5. **Honest Benchmark Methodology**:
   - Performance benchmarks use JMH with `@State(Scope.Thread)`, per-invocation book setup (`@Setup(Level.Invocation)`), `Blackhole` consumption, real JVM forking (`@Fork(1)`), host CPU % monitoring, and explicit disclosure of environment limitations.
6. **Defence in Depth for Input Validation**:
   - Invalid orders are rejected at two independent layers: (a) the HTTP boundary via Jakarta Bean Validation (`@Valid` on the controller) before the gateway is called, and (b) the domain model (`Order` constructor guards) as a second line of defence for programmatic callers bypassing the REST layer.
