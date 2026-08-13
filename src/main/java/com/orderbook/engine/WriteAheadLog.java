package com.orderbook.engine;

import com.orderbook.model.Order;
import com.orderbook.model.Trade;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class WriteAheadLog implements AutoCloseable {
    private final File logFile;
    private final PrintWriter writer;

    public WriteAheadLog(File logFile) throws IOException {
        this.logFile = logFile;
        this.writer = new PrintWriter(new BufferedWriter(new FileWriter(logFile, StandardCharsets.UTF_8, true)), true);
    }

    public synchronized void logSubmitted(Order order) {
        OrderSubmittedEvent event = new OrderSubmittedEvent(order);
        writer.println(event.serialize());
        writer.flush();
    }

    public synchronized void logCancelled(String orderId) {
        OrderCancelledEvent event = new OrderCancelledEvent(orderId, System.currentTimeMillis());
        writer.println(event.serialize());
        writer.flush();
    }

    public synchronized void logTrade(Trade trade) {
        TradeExecutedEvent event = new TradeExecutedEvent(trade);
        writer.println(event.serialize());
        writer.flush();
    }

    public File getLogFile() {
        return logFile;
    }

    @Override
    public void close() {
        if (writer != null) {
            writer.flush();
            writer.close();
        }
    }

    public static List<WalEvent> readAllEvents(File logFile) throws IOException {
        List<WalEvent> events = new ArrayList<>();
        if (!logFile.exists()) {
            return events;
        }

        List<String> rawLines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(logFile, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    rawLines.add(line);
                }
            }
        }

        for (int i = 0; i < rawLines.size(); i++) {
            String line = rawLines.get(i);
            boolean isLastLine = (i == rawLines.size() - 1);
            try {
                WalEvent event = WalEvent.deserialize(line);
                events.add(event);
            } catch (Exception e) {
                if (isLastLine) {
                    System.err.println("WARNING: Ignored truncated/corrupt trailing line at end of WAL: " + line);
                } else {
                    throw new IllegalStateException("Corrupted WAL entry in middle of file at line " + (i + 1) + ": " + line, e);
                }
            }
        }

        return events;
    }

    public static MatchingEngine recoverFromLog(File logFile) throws IOException {
        MatchingEngine engine = new MatchingEngine();
        List<WalEvent> events = readAllEvents(logFile);
        for (WalEvent event : events) {
            if (event instanceof OrderSubmittedEvent submitEvent) {
                engine.submit(submitEvent.toOrder());
            } else if (event instanceof OrderCancelledEvent cancelEvent) {
                engine.cancel(cancelEvent.orderId());
            }
        }
        return engine;
    }
}
