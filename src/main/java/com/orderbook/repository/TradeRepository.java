package com.orderbook.repository;

import com.orderbook.model.TradeRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TradeRepository extends JpaRepository<TradeRecord, Long> {
    List<TradeRecord> findByUserIdOrderByTimestampDesc(Long userId);
    List<TradeRecord> findByUserIdAndSymbolOrderByTimestampDesc(Long userId, String symbol);
}
