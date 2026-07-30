package com.financehub.domain.stock;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface HoldingRepository extends JpaRepository<Holding, Long> {

    List<Holding> findByAccountIdOrderBySymbolAsc(Long accountId);

    Optional<Holding> findByIdAndAccountId(Long id, Long accountId);

    @Query(value = "SELECT DISTINCT symbol FROM holdings", nativeQuery = true)
    List<String> findDistinctSymbolsInUse();
}
