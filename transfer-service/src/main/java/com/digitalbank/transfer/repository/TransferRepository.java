package com.digitalbank.transfer.repository;

import com.digitalbank.transfer.model.Transfer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    Optional<Transfer> findByInitiatedByAndIdempotencyKey(String initiatedBy, String idempotencyKey);

    Page<Transfer> findByInitiatedByOrderByCreatedAtDesc(String initiatedBy, Pageable pageable);

    Page<Transfer> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
