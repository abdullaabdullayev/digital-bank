package com.digitalbank.account.repository;

import com.digitalbank.account.model.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    boolean existsByNationalIdOrEmail(String nationalId, String email);

    boolean existsByKeycloakUserId(String keycloakUserId);

    boolean existsByIdAndKeycloakUserId(UUID id, String keycloakUserId);

    Optional<Customer> findByKeycloakUserId(String keycloakUserId);

    Optional<Customer> findByEmail(String email);
}
