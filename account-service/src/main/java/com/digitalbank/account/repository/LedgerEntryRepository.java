package com.digitalbank.account.repository;

import com.digitalbank.account.model.LedgerEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    @EntityGraph(attributePaths = "posting")
    Page<LedgerEntry> findByAccountIdOrderByCreatedAtDescIdDesc(UUID accountId, Pageable pageable);

    /** Balance recomputed from the ledger: credits minus debits. Used to verify the stored running total. */
    @Query("""
            select coalesce(sum(case when e.direction = com.digitalbank.account.model.EntryDirection.CREDIT
                                     then e.amount else -e.amount end), 0)
            from LedgerEntry e where e.account.id = :accountId
            """)
    BigDecimal sumByAccount(@Param("accountId") UUID accountId);
}
