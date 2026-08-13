package com.orderbook.benchmark;

import com.orderbook.engine.MatchingEngine;
import com.orderbook.model.Order;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.model.Trade;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.RunnerException;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

@BenchmarkMode({Mode.SampleTime, Mode.Throughput})
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(1)
public class MatchingEngineBenchmark {

    @State(Scope.Thread)
    public static class EmptyBookState {
        public MatchingEngine engine;
        public Order incomingOrder;
        private long counter = 0;

        @Setup(Level.Invocation)
        public void setup() {
            engine = new MatchingEngine();
            counter++;
            incomingOrder = new Order("in_" + counter, "AAPL", "user_in", Side.BUY, OrderType.LIMIT, new BigDecimal("150.00"), 100, 0, Instant.now());
        }
    }

    @State(Scope.Thread)
    public static class Cross1LevelState {
        public MatchingEngine engine;
        public Order incomingOrder;
        private long counter = 0;

        @Setup(Level.Invocation)
        public void setup() {
            engine = new MatchingEngine();
            engine.submit(new Order("ask_1", "AAPL", "seller_1", Side.SELL, OrderType.LIMIT, new BigDecimal("150.00"), 100, 0, Instant.now()));
            counter++;
            incomingOrder = new Order("buy_" + counter, "AAPL", "buyer_1", Side.BUY, OrderType.LIMIT, new BigDecimal("150.00"), 100, 0, Instant.now());
        }
    }

    @State(Scope.Thread)
    public static class Cross5LevelsState {
        public MatchingEngine engine;
        public Order incomingOrder;
        private long counter = 0;

        @Setup(Level.Invocation)
        public void setup() {
            engine = new MatchingEngine();
            for (int i = 1; i <= 5; i++) {
                engine.submit(new Order("ask_" + i, "AAPL", "seller_" + i, Side.SELL, OrderType.LIMIT, new BigDecimal(150 + i), 100, 0, Instant.now()));
            }
            counter++;
            incomingOrder = new Order("buy_" + counter, "AAPL", "buyer_1", Side.BUY, OrderType.LIMIT, new BigDecimal("155.00"), 500, 0, Instant.now());
        }
    }

    @State(Scope.Thread)
    public static class Cross20LevelsState {
        public MatchingEngine engine;
        public Order incomingOrder;
        private long counter = 0;

        @Setup(Level.Invocation)
        public void setup() {
            engine = new MatchingEngine();
            for (int i = 1; i <= 20; i++) {
                engine.submit(new Order("ask_" + i, "AAPL", "seller_" + i, Side.SELL, OrderType.LIMIT, new BigDecimal(150 + i), 100, 0, Instant.now()));
            }
            counter++;
            incomingOrder = new Order("buy_" + counter, "AAPL", "buyer_1", Side.BUY, OrderType.LIMIT, new BigDecimal("170.00"), 2000, 0, Instant.now());
        }
    }

    @State(Scope.Thread)
    public static class PopulatedBookState {
        public MatchingEngine engine;
        private long counter = 0;
        private Random random;

        @Setup(Level.Iteration)
        public void setup() {
            engine = new MatchingEngine();
            random = new Random(42);
            for (int i = 0; i < 250; i++) {
                int priceOffset = 1 + random.nextInt(50);
                BigDecimal price = new BigDecimal(150 - priceOffset);
                engine.submit(new Order("seed_bid_" + i, "AAPL", "user_bid_" + i, Side.BUY, OrderType.LIMIT, price, 10 + random.nextInt(90), 0, Instant.now()));
            }
            for (int i = 0; i < 250; i++) {
                int priceOffset = 1 + random.nextInt(50);
                BigDecimal price = new BigDecimal(150 + priceOffset);
                engine.submit(new Order("seed_ask_" + i, "AAPL", "user_ask_" + i, Side.SELL, OrderType.LIMIT, price, 10 + random.nextInt(90), 0, Instant.now()));
            }
        }

        public Order nextOrder() {
            counter++;
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            OrderType type = random.nextInt(10) < 2 ? OrderType.MARKET : OrderType.LIMIT;
            BigDecimal price = type == OrderType.LIMIT ? new BigDecimal(100 + random.nextInt(100)) : null;
            return new Order("rand_" + counter, "AAPL", "trader_" + (counter % 100), side, type, price, 10 + random.nextInt(50), 0, Instant.now());
        }
    }

    @Benchmark
    public void emptyBookInsertion(EmptyBookState state, Blackhole bh) {
        List<Trade> trades = state.engine.submit(state.incomingOrder);
        bh.consume(trades);
    }

    @Benchmark
    public void cross1Level(Cross1LevelState state, Blackhole bh) {
        List<Trade> trades = state.engine.submit(state.incomingOrder);
        bh.consume(trades);
    }

    @Benchmark
    public void cross5Levels(Cross5LevelsState state, Blackhole bh) {
        List<Trade> trades = state.engine.submit(state.incomingOrder);
        bh.consume(trades);
    }

    @Benchmark
    public void cross20Levels(Cross20LevelsState state, Blackhole bh) {
        List<Trade> trades = state.engine.submit(state.incomingOrder);
        bh.consume(trades);
    }

    @Benchmark
    public void randomizedStreamThroughput(PopulatedBookState state, Blackhole bh) {
        List<Trade> trades = state.engine.submit(state.nextOrder());
        bh.consume(trades);
    }

    public static void main(String[] args) throws RunnerException {
        Options opt = new OptionsBuilder()
                .include(MatchingEngineBenchmark.class.getSimpleName())
                .forks(1)
                .shouldFailOnError(true)
                .build();
        new Runner(opt).run();
    }
}
