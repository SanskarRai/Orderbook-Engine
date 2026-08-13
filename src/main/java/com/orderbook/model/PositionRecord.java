package com.orderbook.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(
    name = "position_records",
    uniqueConstraints = @UniqueConstraint(columnNames = {"userId", "symbol"})
)
public class PositionRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false, length = 20)
    private String symbol;

    @Column(nullable = false)
    private int currentQty;

    @Column(nullable = false)
    private double avgBuyPrice;

    @Column(nullable = false)
    private double avgSellPrice;

    @Column(nullable = false)
    private int totalBoughtQty;

    @Column(nullable = false)
    private int totalSoldQty;

    @Column(nullable = false)
    private double realizedPnL;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    // Constructors
    public PositionRecord() {}

    public PositionRecord(Long userId, String symbol) {
        this.userId = userId;
        this.symbol = symbol;
    }

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }

    public int getCurrentQty() { return currentQty; }
    public void setCurrentQty(int currentQty) { this.currentQty = currentQty; }

    public double getAvgBuyPrice() { return avgBuyPrice; }
    public void setAvgBuyPrice(double avgBuyPrice) { this.avgBuyPrice = avgBuyPrice; }

    public double getAvgSellPrice() { return avgSellPrice; }
    public void setAvgSellPrice(double avgSellPrice) { this.avgSellPrice = avgSellPrice; }

    public int getTotalBoughtQty() { return totalBoughtQty; }
    public void setTotalBoughtQty(int totalBoughtQty) { this.totalBoughtQty = totalBoughtQty; }

    public int getTotalSoldQty() { return totalSoldQty; }
    public void setTotalSoldQty(int totalSoldQty) { this.totalSoldQty = totalSoldQty; }

    public double getRealizedPnL() { return realizedPnL; }
    public void setRealizedPnL(double realizedPnL) { this.realizedPnL = realizedPnL; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
