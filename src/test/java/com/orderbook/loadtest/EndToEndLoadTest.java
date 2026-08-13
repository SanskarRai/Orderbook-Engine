package com.orderbook.loadtest;

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public class EndToEndLoadTest {

    private static final String TARGET_URL = "http://localhost:8080/api/orders";
    private static final AtomicLong ORDER_ID_SEQ = new AtomicLong(0);
    private static final long RUN_START_TIME = System.currentTimeMillis();

    public static class LoadStageResult {
        public final int stage;
        public final int targetRps;
        public final double actualRps;
        public final double elapsedSec;
        public final long requestsSent;
        public final long requestsCompleted;
        public final long errorCount;
        public final double avgCpuPercent;
        public final double p50Ms;
        public final double p95Ms;
        public final double p99Ms;

        public LoadStageResult(int stage, int targetRps, double actualRps, double elapsedSec,
                               long requestsSent, long requestsCompleted, long errorCount,
                               double avgCpuPercent, double p50Ms, double p95Ms, double p99Ms) {
            this.stage = stage;
            this.targetRps = targetRps;
            this.actualRps = actualRps;
            this.elapsedSec = elapsedSec;
            this.requestsSent = requestsSent;
            this.requestsCompleted = requestsCompleted;
            this.errorCount = errorCount;
            this.avgCpuPercent = avgCpuPercent;
            this.p50Ms = p50Ms;
            this.p95Ms = p95Ms;
            this.p99Ms = p99Ms;
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=================================================================");
        System.out.println("      STARTING END-TO-END REST + WEBSOCKET LOAD TEST             ");
        System.out.println("Target: " + TARGET_URL);
        System.out.println("=================================================================");

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .executor(Executors.newFixedThreadPool(64))
                .build();

        OperatingSystemMXBean osBean = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);

        // Server health check
        try {
            HttpRequest pingReq = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:8080/api/orders/book/AAPL"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(pingReq, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                System.err.println("Server responded with status " + response.statusCode());
            }
        } catch (Exception e) {
            System.err.println("ERROR: Spring Boot app not running at http://localhost:8080");
            System.exit(1);
        }

        int[] rpsRamp = {100, 400, 800, 1200, 1600, 2000};
        double targetStageDurationSec = 5.0;
        List<LoadStageResult> stageResults = new ArrayList<>();
        Random random = new Random(42);

        for (int i = 0; i < rpsRamp.length; i++) {
            int targetRps = rpsRamp[i];
            System.out.printf("Running Stage %d/%d: Target RPS = %d (Strict 5.0s Cutoff)...\n", i + 1, rpsRamp.length, targetRps);

            ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);
            List<Long> latenciesNanos = Collections.synchronizedList(new ArrayList<>());
            List<Double> cpuSamples = Collections.synchronizedList(new ArrayList<>());

            AtomicLong sentCounter = new AtomicLong(0);
            AtomicLong completedCounter = new AtomicLong(0);
            AtomicLong errorCounter = new AtomicLong(0);

            long intervalNanos = (long) (1_000_000_000.0 / targetRps);
            long stageStartNanos = System.nanoTime();
            long stageCutoffNanos = stageStartNanos + (long) (targetStageDurationSec * 1_000_000_000L);

            // CPU Monitor sampler (every 1000ms)
            ScheduledExecutorService cpuSampler = Executors.newSingleThreadScheduledExecutor();
            cpuSampler.scheduleAtFixedRate(() -> {
                double cpu = osBean.getCpuLoad() * 100.0;
                if (cpu >= 0) {
                    cpuSamples.add(cpu);
                }
            }, 500, 1000, TimeUnit.MILLISECONDS);

            Runnable task = () -> {
                // Strict 5.0s cutoff
                if (System.nanoTime() >= stageCutoffNanos) {
                    return;
                }
                long reqSeq = ORDER_ID_SEQ.incrementAndGet();
                String orderId = "ord_load_" + RUN_START_TIME + "_" + reqSeq;
                String side = random.nextBoolean() ? "BUY" : "SELL";
                String type = random.nextInt(10) < 2 ? "MARKET" : "LIMIT";
                String priceStr = type.equals("LIMIT") ? String.format("%.2f", 140.0 + random.nextDouble() * 20.0) : "null";

                String jsonPayload;
                if (type.equals("LIMIT")) {
                    jsonPayload = String.format("{\"id\":\"%s\",\"symbol\":\"AAPL\",\"userId\":\"user_%d\",\"side\":\"%s\",\"type\":\"%s\",\"price\":%s,\"quantity\":10}",
                            orderId, reqSeq % 50, side, type, priceStr);
                } else {
                    jsonPayload = String.format("{\"id\":\"%s\",\"symbol\":\"AAPL\",\"userId\":\"user_%d\",\"side\":\"%s\",\"type\":\"%s\",\"quantity\":10}",
                            orderId, reqSeq % 50, side, type);
                }

                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(TARGET_URL))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(jsonPayload))
                        .build();

                long reqStart = System.nanoTime();
                sentCounter.incrementAndGet();

                client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                        .thenAccept(res -> {
                            long reqLatency = System.nanoTime() - reqStart;
                            if (res.statusCode() == 202 || res.statusCode() == 200) {
                                completedCounter.incrementAndGet();
                                latenciesNanos.add(reqLatency);
                            } else {
                                errorCounter.incrementAndGet();
                            }
                        })
                        .exceptionally(ex -> {
                            errorCounter.incrementAndGet();
                            return null;
                        });
            };

            ScheduledFuture<?> future = scheduler.scheduleAtFixedRate(task, 0, intervalNanos, TimeUnit.NANOSECONDS);

            // Wait until stageCutoffNanos plus 500ms grace period for outstanding HTTP callbacks
            long sleepMillis = (long) ((stageCutoffNanos - System.nanoTime()) / 1_000_000.0) + 500;
            if (sleepMillis > 0) {
                Thread.sleep(sleepMillis);
            }

            future.cancel(true);
            scheduler.shutdownNow();
            cpuSampler.shutdownNow();

            long totalStageNanos = System.nanoTime() - stageStartNanos;
            double actualElapsedSec = totalStageNanos / 1_000_000_000.0;
            double actualRps = sentCounter.get() / actualElapsedSec;

            double avgCpu = cpuSamples.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);

            List<Long> sortedLatencies = new ArrayList<>(latenciesNanos);
            Collections.sort(sortedLatencies);

            double p50 = sortedLatencies.isEmpty() ? 0 : sortedLatencies.get((int) (sortedLatencies.size() * 0.50)) / 1_000_000.0;
            double p95 = sortedLatencies.isEmpty() ? 0 : sortedLatencies.get((int) (sortedLatencies.size() * 0.95)) / 1_000_000.0;
            double p99 = sortedLatencies.isEmpty() ? 0 : sortedLatencies.get((int) (sortedLatencies.size() * 0.99)) / 1_000_000.0;

            LoadStageResult stageRes = new LoadStageResult(i + 1, targetRps, actualRps, actualElapsedSec,
                    sentCounter.get(), completedCounter.get(), errorCounter.get(), avgCpu, p50, p95, p99);
            stageResults.add(stageRes);
        }

        System.out.println("\n==========================================================================================================");
        System.out.println("                                  END-TO-END LOAD TEST RESULTS                                            ");
        System.out.println("==========================================================================================================");
        System.out.printf("%-6s | %-10s | %-10s | %-10s | %-10s | %-10s | %-8s | %-8s | %-8s | %-8s\n",
                "Stage", "Target RPS", "Actual RPS", "Duration", "Sent", "Completed", "CPU %", "p50 (ms)", "p95 (ms)", "p99 (ms)");
        System.out.println("----------------------------------------------------------------------------------------------------------");
        for (LoadStageResult r : stageResults) {
            System.out.printf("%-6d | %-10d | %-10.1f | %-10.2fs | %-10d | %-10d | %-8.1f%% | %-8.3f | %-8.3f | %-8.3f\n",
                    r.stage, r.targetRps, r.actualRps, r.elapsedSec, r.requestsSent, r.requestsCompleted, r.avgCpuPercent, r.p50Ms, r.p95Ms, r.p99Ms);
        }
        System.out.println("==========================================================================================================");
    }
}
