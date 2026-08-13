package com.orderbook.repository;

import com.orderbook.model.PositionRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PositionRepository extends JpaRepository<PositionRecord, Long> {
    List<PositionRecord> findByUserId(Long userId);
    Optional<PositionRecord> findByUserIdAndSymbol(Long userId, String symbol);
}
